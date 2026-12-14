import { reconcile } from "../_shared/reconcile.ts";
import { digest, env, HttpError, json, rpc, serve } from "../_shared/runtime.ts";
import { minorUnits } from "../_shared/verification.mjs";
import { provider } from "../_shared/merchant.ts";
const b64 = (bytes: Uint8Array) => btoa(Array.from(bytes, x => String.fromCharCode(x)).join("")).replaceAll("+","-").replaceAll("/","_").replaceAll("=","");
const encode = (value: unknown) => b64(new TextEncoder().encode(JSON.stringify(value)));
async function firebase() {
  const account = JSON.parse(env("FIREBASE_SERVICE_ACCOUNT_JSON"));
  const der = Uint8Array.from(atob(account.private_key.replace(/-----[^-]+-----|\s/g,"")), c => c.charCodeAt(0));
  const key = await crypto.subtle.importKey("pkcs8",der,{ name:"RSASSA-PKCS1-v1_5",hash:"SHA-256" },false,["sign"]);
  const now = Math.floor(Date.now()/1000);
  const jwt = encode({ alg:"RS256",typ:"JWT" })+"."+encode({ iss:account.client_email,scope:"https://www.googleapis.com/auth/firebase.messaging",
    aud:"https://oauth2.googleapis.com/token",iat:now,exp:now+3600 });
  const signature = b64(new Uint8Array(await crypto.subtle.sign("RSASSA-PKCS1-v1_5",key,new TextEncoder().encode(jwt))));
  const response = await fetch("https://oauth2.googleapis.com/token",{ method:"POST",body:new URLSearchParams({
    grant_type:"urn:ietf:params:oauth:grant-type:jwt-bearer",assertion:jwt+"."+signature }) });
  if (!response.ok) throw new HttpError(502,"Push authentication unavailable");
  return { token:(await response.json()).access_token,project:account.project_id };
}
type PushJob = { token: string; profile_id: string; notification_id: string; topic: string };
type RefundJob = { id: string; reference: string; amount: string; bank_ref: string };
async function deliver(job: PushJob, auth: { project: string; token: string }) {
  const res=await fetch("https://fcm.googleapis.com/v1/projects/"+encodeURIComponent(auth.project)+"/messages:send",{
    method:"POST",headers:{ Authorization:"Bearer "+auth.token,"Content-Type":"application/json" },
    body:JSON.stringify({message:{token:job.token,data:{profile_id:job.profile_id,notification_id:job.notification_id,topic:job.topic},android:{priority:"HIGH"}}}),
    signal:AbortSignal.timeout(10000) });
  const err = res.ok ? {} : await res.json();
  const invalid = err.error?.details?.some((d: {errorCode?:string})=>d.errorCode==="UNREGISTERED") ?? false;
  if (res.ok || invalid) await rpc("push_finish",{nid:job.notification_id,device_token:job.token,invalid});
}
async function checkRefund(q: RefundJob) {
  const result=await provider("/validator/api/merchantTransIDvalidationAPI.php",{refund_ref_id:q.reference});
  if (result.refund_ref_id!==q.reference || !["refunded","cancelled"].includes(result.status)) return;
  if (result.status==="refunded" && (minorUnits(result.refund_amount)!==minorUnits(q.amount) || (result.bank_tran_id && result.bank_tran_id!==q.bank_ref))) return;
  await rpc("refund_resolve",{request_key:q.id,success:result.status==="refunded"});
}
async function batches<T>(items:T[], run:(value:T)=>Promise<void>) {
  for(let i=0;i<items.length;i+=8) await Promise.allSettled(items.slice(i,i+8).map(run));
}
serve(async req => {
  if (req.method!=="POST" || await digest(req.headers.get("x-dispatch-key")??"")!==await digest(env("DISPATCH_SECRET"))) throw new HttpError(403,"Forbidden");
  await rpc("salon_tick",{});
  const [sales,refunds,jobs] = await Promise.all([rpc("gateway_due",{}),rpc("refund_jobs",{}),rpc("push_claim",{})]);
  await Promise.all([batches<string>(sales,reconcile),batches<RefundJob>(refunds,checkRefund)]);
  if (jobs.length) {
    const auth=await firebase();
    await batches<PushJob>(jobs,job=>deliver(job,auth));
  }
  return json({claimed:jobs.length});
});
