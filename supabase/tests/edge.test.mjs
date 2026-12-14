import {test} from "node:test";
import assert from "node:assert/strict";

const handlers={};
let registering;
const settings={SUPABASE_URL:"https://salon.test",SUPABASE_ANON_KEY:"test-public",SUPABASE_SERVICE_ROLE_KEY:"test-server",
  SSLCOMMERZ_MODE:"sandbox",SSLCOMMERZ_STORE_ID:"test-store",SSLCOMMERZ_STORE_PASSWORD:"test-merchant"};
globalThis.Deno={env:{get:key=>settings[key]},serve:fn=>{handlers[registering]=fn}};
for(const name of ["staff","checkout","payment-callback","dispatch"]) {
  registering=name;await import("../functions/"+name+"/index.ts");
}
const post=(name,input,token)=>handlers[name](new Request("https://salon.test/"+name,{method:"POST",headers:token?{Authorization:"Bearer "+token}:{},body:JSON.stringify(input)}));
function network(t,fn){t.mock.method(globalThis,"fetch",async(url,init)=>{const result=await fn(new URL(url),init);return Response.json(result)})}
test("staff sign-in uses the assigned identity and the Auth password endpoint",async t=>{
  const paths=[];network(t,(u,i)=>{paths.push(u.pathname);
    if(u.pathname.endsWith("rate_take"))return true;
    if(u.pathname.endsWith("staff_login_identity"))return "assigned@staff.invalid";
    assert.equal(u.search,"?grant_type=password");assert.equal(JSON.parse(i.body).email,"assigned@staff.invalid");assert.equal(i.headers.apikey,"test-public");return {access_token:"test-access"};
  });
  const result=await post("staff",{action:"login",code:"LT-11",password:"test password"});
  assert.equal(result.status,200);assert.equal((await result.json()).access_token,"test-access");assert.equal(paths.length,4);
});
test("staff rate limit stops the authorization request",async t=>{network(t,()=>false);assert.equal((await post("staff",{action:"login",code:"LT-11"})).status,429)});
test("staff creation requires an authenticated administrator",async()=>{assert.equal((await post("staff",{action:"create"})).status,401)});
test("an inactive employee receives a generic sign-in error",async t=>{network(t,u=>u.pathname.endsWith("rate_take")?true:null);assert.equal((await post("staff",{action:"login",code:"LT-12"})).status,401)});
test("payment callback settles only after merchant validation",async t=>{
 const tx="a".repeat(28), val="validated-ref";let settled=false;
 network(t,(u,i)=>{if(u.hostname==="sandbox.sslcommerz.com"){assert.equal(u.searchParams.get("val_id"),val);return {status:"VALID",tran_id:tx,val_id:val,bank_tran_id:"bank",
   risk_level:"0",currency:"BDT",amount:"85.00"}}
 assert.ok(u.pathname.endsWith("gateway_verified"));assert.equal(JSON.parse(i.body).total,"85.00");settled=true;return {status:"successful"}});
 const r=await handlers["payment-callback"](new Request("https://salon.test",{method:"POST",body:new URLSearchParams({tran_id:tx,val_id:val,amount:"1.00"})}));
 assert.equal(r.status,200);assert.equal(settled,true);
});
test("unverified payment remains unposted",async t=>{
 let calls=0;network(t,()=>{calls++;return {status:"PENDING"}});
 const r=await handlers["payment-callback"](new Request("https://salon.test",{method:"POST",body:new URLSearchParams({tran_id:"b".repeat(28),val_id:"pending"})}));
 assert.equal(r.status,422);assert.equal(calls,1);
});
test("a caller cancellation does not settle or fail the invoice",async t=>{
 let calls=0;network(t,()=>{calls++;return {element:[]}});const r=await handlers["payment-callback"](new Request("https://salon.test",{method:"POST",body:new URLSearchParams({tran_id:"c".repeat(28)})}));
 assert.equal(r.status,200);assert.equal(calls,1);
});
test("existing hosted checkout is reused for a retry",async t=>{
 network(t,(u,i)=>{assert.ok(u.pathname.endsWith("gateway_begin"));assert.equal(i.headers.Authorization,"Bearer customer-token");return {url:"https://sandbox.sslcommerz.com/hosted"}});
 const r=await post("checkout",{id:"72e71bb0-7b9b-4c95-bcda-fb2ce7538857",method:"bkash"},"customer-token");
 assert.equal((await r.json()).url,"https://sandbox.sslcommerz.com/hosted");
});
test("dispatch is limited to the configured scheduler",async()=>{settings.DISPATCH_SECRET="local-test";assert.equal((await post("dispatch",{})).status,403)});
test("scheduler processes due business events without Firebase when outbox is empty",async t=>{
 const calls=[];network(t,u=>{calls.push(u.pathname.split("/").pop());return []});settings.DISPATCH_SECRET="local-test";
 const r=await handlers.dispatch(new Request("https://salon.test",{method:"POST",headers:{"x-dispatch-key":"local-test"}}));
 assert.equal(r.status,200);assert.deepEqual(calls,["salon_tick","gateway_due","refund_jobs","push_claim"]);
});

test("dispatch sends an account-bound FCM message and acknowledges delivery",async t=>{
  const keys=await crypto.subtle.generateKey({name:"RSASSA-PKCS1-v1_5",modulusLength:2048,publicExponent:new Uint8Array([1,0,1]),hash:"SHA-256"},true,["sign","verify"]);
  const pem=Buffer.from(await crypto.subtle.exportKey("pkcs8",keys.privateKey)).toString("base64");
  settings.FIREBASE_SERVICE_ACCOUNT_JSON=JSON.stringify({private_key:"-----BEGIN PRIVATE KEY-----\n"+pem+"\n-----END PRIVATE KEY-----",
    client_email:"fixture@example.invalid",project_id:"fixture-project"});
  let acknowledged=false;
  network(t,(u,i)=>{
    if(u.pathname.endsWith("push_claim")) return [{token:"fixture-device",notification_id:"fixture-id",profile_id:"fixture-member",topic:"bookings"}];
    if(u.hostname==="oauth2.googleapis.com") {assert.ok(i.body.get("assertion").split(".").length===3);return {access_token:"fixture-oauth"}}
    if(u.hostname==="fcm.googleapis.com"){const m=JSON.parse(i.body).message;assert.equal(m.data.profile_id,"fixture-member");assert.equal(m.token,"fixture-device");return {name:"delivered"}}
    if(u.pathname.endsWith("push_finish")){assert.deepEqual(JSON.parse(i.body),{nid:"fixture-id",device_token:"fixture-device",invalid:false});acknowledged=true}
    return [];
  });
  settings.DISPATCH_SECRET="local-test";
  const r=await handlers.dispatch(new Request("https://salon.test",{method:"POST",headers:{"x-dispatch-key":"local-test"}}));
  assert.equal(r.status,200);assert.ok(acknowledged);
});
test("scheduled reconciliation recovers a missed payment notification",async t=>{
  const tx="d".repeat(28), sale={status:"VALIDATED",tran_id:tx,val_id:"known",amount:"90.00",currency:"BDT",bank_tran_id:"bank",risk_level:"0"};
  let verified=false;settings.DISPATCH_SECRET="local-test";
  network(t,(u,i)=>{
    if(u.pathname.endsWith("gateway_due"))return [tx];
    if(u.pathname.endsWith("merchantTransIDvalidationAPI.php"))return {element:[sale]};
    if(u.pathname.endsWith("validationserverAPI.php"))return sale;
    if(u.pathname.endsWith("gateway_verified")){assert.equal(JSON.parse(i.body).validation,"known");verified=true}
    return [];
  });
  await handlers.dispatch(new Request("https://salon.test",{method:"POST",headers:{"x-dispatch-key":"local-test"}}));assert.ok(verified);
});
test("hosted bKash checkout uses the invoice amount and customer billing details",async t=>{
 let saved=false;
 network(t,(u,i)=>{
  if(u.pathname.endsWith("gateway_begin"))return {transaction:"f".repeat(28),amount:"65.55",currency:"BDT",method:"bkash",
   name:"Test member",email:"test@fixture.invalid",phone:"+8801700000000",address:"Test street",city:"Dhaka",country:"Bangladesh"};
  if(u.pathname.endsWith("gateway_lease"))return true;
  if(u.pathname.endsWith("/gwprocess/v4/api.php")) {
   assert.equal(i.body.get("total_amount"),"65.55");assert.equal(i.body.get("multi_card_name"),"bkash");assert.equal(i.body.get("cus_add1"),"Test street");
   return {status:"SUCCESS",GatewayPageURL:"https://sandbox.sslcommerz.com/pay"};
  }
  assert.ok(u.pathname.endsWith("gateway_saved"));saved=true;return null;
 });
 const result=await post("checkout",{id:"72e71bb0-7b9b-4c95-bcda-fb2ce7538857",method:"bkash",amount:0},"customer-token");
 assert.equal(result.status,200);assert.ok(saved);
});
test("definitive merchant initialization failure releases the invoice tender",async t=>{
 let released=false;
 network(t,u=>{
  if(u.pathname.endsWith("gateway_begin"))return {transaction:"e".repeat(28),amount:"10",currency:"BDT",method:"online"};
  if(u.pathname.endsWith("gateway_lease"))return true;
  if(u.pathname.endsWith("/gwprocess/v4/api.php"))return {status:"FAILED"};
  assert.ok(u.pathname.endsWith("gateway_init_rejected"));released=true;return null;
 });
 const result=await post("checkout",{id:"72e71bb0-7b9b-4c95-bcda-fb2ce7538857",method:"online"},"customer-token");
 assert.equal(result.status,502);assert.ok(released);
});
test("mismatched provider refund amount keeps the ledger unposted",async t=>{
 let posted=false;settings.DISPATCH_SECRET="local-test";
 network(t,u=>{
  if(u.pathname.endsWith("refund_jobs"))return [{id:"refund",reference:"r1",amount:"30",bank_ref:"bank"}];
  if(u.pathname.endsWith("merchantTransIDvalidationAPI.php"))return {status:"refunded",refund_ref_id:"r1",refund_amount:"21.00",bank_tran_id:"bank"};
  if(u.pathname.endsWith("refund_resolve"))posted=true;
  return [];
 });
 const r=await handlers.dispatch(new Request("https://salon.test",{method:"POST",headers:{"x-dispatch-key":"local-test"}}));
 assert.equal(r.status,200);assert.equal(posted,false);
});
