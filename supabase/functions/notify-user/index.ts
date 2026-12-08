import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import { importPKCS8, SignJWT } from "npm:jose@5.9.6";
const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info", "Access-Control-Allow-Methods": "POST, OPTIONS" };
async function firebaseAccessToken(sa: Record<string,string>) {
  const key = await importPKCS8(sa.private_key, "RS256");
  const now = Math.floor(Date.now()/1000);
  const assertion = await new SignJWT({scope:"https://www.googleapis.com/auth/firebase.messaging"})
    .setProtectedHeader({alg:"RS256",typ:"JWT"}).setIssuer(sa.client_email).setSubject(sa.client_email)
    .setAudience("https://oauth2.googleapis.com/token").setIssuedAt(now).setExpirationTime(now+3600).sign(key);
  const res = await fetch("https://oauth2.googleapis.com/token",{method:"POST",headers:{"Content-Type":"application/x-www-form-urlencoded"},body:new URLSearchParams({grant_type:"urn:ietf:params:oauth:grant-type:jwt-bearer",assertion})});
  const result=await res.json(); if(!res.ok) throw new Error(result.error_description||"Firebase OAuth token request failed."); return result.access_token as string;
}
Deno.serve(async(req)=>{
 if(req.method==="OPTIONS") return new Response("ok",{headers:cors});
 if(req.method!=="POST") return new Response("Method not allowed",{status:405,headers:cors});
 try {
  const authorization=req.headers.get("Authorization")||"";
  if(!authorization.startsWith("Bearer ")) return new Response(JSON.stringify({error:"Sign-in required."}),{status:401,headers:{...cors,"Content-Type":"application/json"}});
  const url=Deno.env.get("SUPABASE_URL")!, anon=Deno.env.get("SUPABASE_ANON_KEY")!, service=Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
  const userClient=createClient(url,anon,{global:{headers:{Authorization:authorization}}});
  const {data:authData,error:authError}=await userClient.auth.getUser();
  if(authError||!authData.user) return new Response(JSON.stringify({error:"Invalid session."}),{status:401,headers:{...cors,"Content-Type":"application/json"}});
  const userId=authData.user.id, admin=createClient(url,service), body=await req.json();
  const type=String(body.type||""), recordId=String(body.record_id||"");
  if(!recordId||!["incoming_call","chat_message"].includes(type)) return new Response(JSON.stringify({error:"Unsupported notification request."}),{status:400,headers:{...cors,"Content-Type":"application/json"}});
  let recipientId="", title="", messageBody="";
  const data:Record<string,string>={type};
  if(type==="incoming_call"){
   const {data:call,error}=await admin.from("calls").select("id,caller_id,callee_id,call_type,status").eq("id",recordId).maybeSingle();
   if(error||!call||call.caller_id!==userId||call.status!=="ringing") return new Response(JSON.stringify({error:"Call not found or not permitted."}),{status:403,headers:{...cors,"Content-Type":"application/json"}});
   recipientId=call.callee_id;
   const {data:caller}=await admin.from("profiles").select("display_name,username").eq("id",userId).maybeSingle();
   const callerName=caller?.display_name||caller?.username||"Your friend";
   title=`Incoming ${call.call_type} call`; messageBody=`${callerName} is calling you`;
   data.call_id=call.id; data.call_type=call.call_type; data.caller_name=callerName;
  } else {
   const {data:message,error}=await admin.from("messages").select("id,conversation_id,sender_id,body").eq("id",recordId).maybeSingle();
   if(error||!message||message.sender_id!==userId) return new Response(JSON.stringify({error:"Message not found or not permitted."}),{status:403,headers:{...cors,"Content-Type":"application/json"}});
   const {data:members}=await admin.from("conversation_members").select("user_id").eq("conversation_id",message.conversation_id).neq("user_id",userId);
   recipientId=members?.[0]?.user_id||"";
   const {data:sender}=await admin.from("profiles").select("display_name,username").eq("id",userId).maybeSingle();
   title=sender?.display_name||sender?.username||"Your friend"; messageBody=message.body||"Sent you an attachment";
   data.conversation_id=message.conversation_id; data.sender_id=userId;
  }
  if(!recipientId) return new Response(JSON.stringify({sent:0,reason:"No recipient."}),{headers:{...cors,"Content-Type":"application/json"}});
  const {data:tokens,error:tokenError}=await admin.from("device_push_tokens").select("token").eq("user_id",recipientId);
  if(tokenError) throw tokenError;
  if(!tokens?.length) return new Response(JSON.stringify({sent:0,reason:"Recipient has no registered device."}),{headers:{...cors,"Content-Type":"application/json"}});
  const saText=Deno.env.get("FIREBASE_SERVICE_ACCOUNT_JSON");
  if(!saText) throw new Error("Firebase service account secret is not configured.");
  const sa=JSON.parse(saText), projectId=sa.project_id||Deno.env.get("FIREBASE_PROJECT_ID");
  if(!projectId) throw new Error("Firebase project ID is missing.");
  const accessToken=await firebaseAccessToken(sa); let sent=0; const failures:string[]=[];
  for(const item of tokens){
   const response=await fetch(`https://fcm.googleapis.com/v1/projects/${projectId}/messages:send`,{
    method:"POST",headers:{Authorization:`Bearer ${accessToken}`,"Content-Type":"application/json"},
    body:JSON.stringify({message:{token:item.token,data:{...data,title,body:messageBody},android:{priority:"HIGH",ttl:type==="incoming_call"?"45s":"3600s"}}})
   });
   if(response.ok) sent++; else failures.push(await response.text());
  }
  return new Response(JSON.stringify({sent,failed:failures.length}),{headers:{...cors,"Content-Type":"application/json"}});
 } catch(error) {
  return new Response(JSON.stringify({error:error instanceof Error?error.message:"Notification send failed."}),{status:500,headers:{...cors,"Content-Type":"application/json"}});
 }
});
