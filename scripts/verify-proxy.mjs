import { execFileSync } from "node:child_process";
import assert from "node:assert/strict";
import { randomUUID,createHmac } from "node:crypto";
import { readFileSync } from "node:fs";
const clients=[];
const base=process.env.PROXY_TEST_BASE_URL??"http://frontend:8080";
const ca=process.env.PROXY_TEST_CA_FILE;
if(base.startsWith("https:")&&!ca)throw new Error("A trusted test CA is required for HTTPS proxy verification.");
const tls=ca?["--cacert","/tmp/proxy-test-ca.pem"]:[];
function docker(...args){try{return execFileSync("docker",args,{encoding:"utf8",stdio:["ignore","pipe","pipe"]}).trim();}catch{throw new Error("Docker proxy test operation failed; verify the local stack/network.");}}
function curl(client,path,args=[]){return docker("exec",client,"curl","-sS",...tls,"--fail-with-body","-c","/tmp/cookies","-b","/tmp/cookies",...args,`${base}${path}`);}
try {
 const rateKey=readFileSync(new URL("../.env",import.meta.url),"utf8").split("\n").find(line=>line.startsWith("AUTH_RATE_LIMIT_KEY="))?.split("=")[1];
 assert.ok(rateKey,"Local test key is required");
 for(const ip of ["172.29.4.20","172.29.4.21"]){
  const key="LOGIN_IP_"+createHmac("sha256",Buffer.from(rateKey,"hex")).update(ip).digest("hex");
  // Separate fixture administration; never changes business data or the IP cap.
  docker("exec","multi-tenant-saas-postgres-1","psql","-U","bootstrap_admin","-d","saas","-v","ON_ERROR_STOP=1","-c",`delete from identity.rate_limit_buckets where bucket_key='${key}'`);
  const id=docker("run","-d","--rm","--network","multi-tenant-saas_default","--ip",ip,"--entrypoint","sleep","multi-tenant-saas-frontend:local","180");clients.push(id);
  if(ca)docker("cp",ca,`${id}:/tmp/proxy-test-ca.pem`);
  const token=JSON.parse(curl(id,"/api/v1/auth/csrf")).token;
  let limited=false;
  for(let attempt=0;attempt<61;attempt++){
   const result=docker("exec",id,"curl","-sS",...tls,"-o","/tmp/response","-w","%{http_code}","-c","/tmp/cookies","-b","/tmp/cookies","-H",`X-CSRF-TOKEN: ${token}`,"-H",`X-Forwarded-For: 203.0.113.${attempt+1}`,"--data-urlencode",`email=${randomUUID()}@example.test`,"--data-urlencode","password=wrong",`${base}/api/v1/auth/login`);
   if(Number(result)===429){assert.ok(attempt>=30,"Fresh IP must receive its own initial budget");limited=true;break;}
   assert.equal(Number(result),401,`Unexpected authentication response at client ${clients.length}, attempt ${attempt+1}`);
  }
  assert.ok(limited,"Forged XFF must not evade the cap, including across a fixed-window boundary");
 }
 console.log("PASS: two real proxy clients have independent 30/min IP budgets; forged XFF cannot change them.");
} finally {for(const id of clients)try{docker("rm","-f",id);}catch{}}
