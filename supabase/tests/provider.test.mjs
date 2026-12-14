import { test } from "node:test";
import assert from "node:assert/strict";
import { minorUnits, providerUrl, verifiedSale } from "../functions/_shared/verification.mjs";

const sale = { status:"VALID", tran_id:"t1", val_id:"v1", amount:"579.90", currency:"BDT", risk_level:"0", bank_tran_id:"bank-1" };
test("verified captured sale preserves exact provider evidence",()=>{
  assert.deepEqual(verifiedSale(sale,"t1","v1"),{ tx:"t1",total:"579.90",ccy:"BDT",validation:"v1",bank:"bank-1" });
  assert.equal(verifiedSale({...sale,status:"VALIDATED"},"t1","v1").total,"579.90");
});
for (const [key,value] of Object.entries({status:"PENDING",currency:"USD",risk_level:"1",bank_tran_id:"",val_id:"different",tran_id:"different",amount:"1e3"})) {
  test("reject inconsistent provider "+key,()=>assert.throws(()=>verifiedSale({...sale,[key]:value},"t1","v1")));
}
test("minor units retain decimals",()=>{ assert.equal(minorUnits("0.09"),9);assert.equal(minorUnits("155.10"),15510); });
test("invalid amounts are never rounded into valid charges",()=>{
  for(const value of [NaN,Infinity,"0.001","-5","2e4","1,000"]) assert.throws(()=>minorUnits(value));
});
test("checkout URLs match the selected merchant environment",()=>{
  assert.equal(providerUrl("https://sandbox.sslcommerz.com/pay",true),"https://sandbox.sslcommerz.com/pay");
  for(const url of ["http://sandbox.sslcommerz.com/pay","https://store.invalid/","https://securepay.sslcommerz.com/","https://x@sandbox.sslcommerz.com/"]) assert.throws(()=>providerUrl(url,true));
});
