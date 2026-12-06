
package cz.modernistrecha.ai;

import android.content.Intent;
import android.util.Log;
import dalvik.system.DexFile;
import java.lang.reflect.*;
import java.util.*;
import org.json.*;

/** Experimental runtime adapter for the CXR-L 1.0.3 API. */
final class RokidBridge {
 static final String TAG="ModerniStrechaRokid";
 static final int AUTH=1001;
 final MainActivity a;
 Object link;
 boolean service, bluetooth, scene, opening, pending;
 int captureId, authAttempt;
 boolean authorizing;
 Class<?> auth;
 final List<Object> callbacks=new ArrayList<>();

 RokidBridge(MainActivity a){this.a=a;}

 Class<?> find(String simple) throws Exception {
  DexFile dex=new DexFile(a.getApplicationInfo().sourceDir);
  try(java.io.Closeable ignored=dex::close){
   Enumeration<String> names=dex.entries();
   while(names.hasMoreElements()){
    String n=names.nextElement();
    if(n.startsWith("com.rokid.")&&(n.endsWith("."+simple)||n.endsWith("$"+simple)))
     return Class.forName(n);
   }
  }
  throw new ClassNotFoundException(simple);
 }

 Object target(Class<?> c) throws Exception {
  try{return c.getField("INSTANCE").get(null);}
  catch(NoSuchFieldException e){return null;}
 }

 static Object call(Object o,String name,Object... args) throws Exception {
  Class<?> c=o instanceof Class?(Class<?>)o:o.getClass();
  for(Method m:c.getMethods()){
   if(!m.getName().equals(name)||m.getParameterCount()!=args.length)continue;
   try{
    return m.invoke(Modifier.isStatic(m.getModifiers())?null:o instanceof Class?null:o,args);
   }catch(IllegalArgumentException e){continue;}
  }
  throw new NoSuchMethodException(c.getName()+"."+name);
 }

 void error(Exception e){
  a.say("Rokid: "+e.getClass().getSimpleName()+" – "+
   (e.getCause()!=null?e.getCause().getMessage():e.getMessage()),false);
 }

 @SuppressWarnings({"unchecked","rawtypes"})
 void authorize(){
  if(authorizing){
   a.say("Rokid: autorizace již probíhá.",false);
   return;
  }
  close();
  authorizing=true;
  final int attempt=++authAttempt;
  a.say("Rokid: kontroluji Hi Rokid a zahajuji autorizaci.",false);
  try{
   Log.i(TAG,"Authorization attempt "+attempt+" started");
   auth=find("AuthorizationHelper");
   Object t=target(auth), helper=t==null?auth:t;
   boolean hi=Boolean.TRUE.equals(call(helper,"isRequiredHiRokidInstalled",a));
   boolean cn=Boolean.TRUE.equals(call(helper,"isRequiredRokidAppInstalled",a));
   if(!hi&&!cn){
    authorizing=false;
    a.say("Rokid: SDK nerozpoznalo kompatibilní Hi Rokid. Aktualizuj Hi Rokid a ověř přihlášení.",false);
    return;
   }
   Class<?> p=find("GlassPermission");
   Object arr=Array.newInstance(p,1);
   Array.set(arr,0,Enum.valueOf((Class)p,"CAMERA"));
   a.say("Rokid: kompatibilní aplikace nalezena, žádám o povolení kamery.",false);
   new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(()->{
    if(authorizing&&authAttempt==attempt){
     authorizing=false;
     Log.e(TAG,"Authorization timeout after 60 seconds, attempt="+attempt);
     a.say("Rokid: autorizace nevrátila výsledek do 60 sekund. Otevři Hi Rokid, ověř spojení a zkus znovu.",false);
    }
   },60000);
   Log.i(TAG,"Calling requestAuthorization, requestCode="+AUTH);
   Object result=call(helper,"requestAuthorization",a,arr,AUTH);
   Log.i(TAG,"requestAuthorization returned type="+
    (result==null?"null":result.getClass().getName()));
   if(result!=null){
    Object code=null, data=null;
    if(result instanceof android.util.Pair){
     android.util.Pair<?,?> pair=(android.util.Pair<?,?>)result;
     code=pair.first;
     data=pair.second;
    }else if(result.getClass().getName().equals("kotlin.Pair")){
     code=call(result,"getFirst");
     data=call(result,"getSecond");
    }
    // A null result can indicate that the consent activity is still pending.
    if(code instanceof Integer&&(data==null||data instanceof Intent)){
     Log.i(TAG,"Processing immediate authorization result: code="+code+", hasData="+(data!=null));
     if(authorizing)authResult((Integer)code,(Intent)data);
     return;
    }
    Log.i(TAG,"No immediate authorization result; waiting for activity callback");
   }
  }catch(Exception e){
   authorizing=false;
   Log.e(TAG,"Authorization failed",e);
   error(e);
  }catch(LinkageError e){
   authorizing=false;
   a.say("Rokid: chyba načtení SDK ("+e.getClass().getSimpleName()+").",false);
  }
 }

 void authResult(int code,Intent data){
  if(!authorizing){
   Log.i(TAG,"Ignoring authorization result without pending request");
   return;
  }
  Log.i(TAG,"Authorization activity result: code="+code+", hasData="+(data!=null));
  authorizing=false;
  try{
   if(auth==null)auth=find("AuthorizationHelper");
   Object t=target(auth);
   Object r=call(t==null?auth:t,"parseAuthorizationResult",code,data);
   Log.i(TAG,"Parsed authorization result="+
    (r==null?"null":r.getClass().getName()));
   if(r==null||!r.getClass().getSimpleName().equals("AuthSuccess")){
    a.say("Rokid: autorizace nebyla udělena ("+
     (r==null?"bez výsledku":r.getClass().getSimpleName())+
     ", kód "+code+").",false);
    return;
   }
   String token=(String)call(r,"getToken");
   if(token==null||token.isEmpty())
    throw new IllegalStateException("Prázdný token");
   a.say("Rokid: autorizace úspěšná, připojuji službu.",false);
   connect(token);
   final Object current=link;
   new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(()->{
    if(current!=null&&current==link&&!scene)
     a.say("Rokid: spojení není připravené. Služba="+service+
      ", Bluetooth="+bluetooth+", displej="+scene+".",false);
   },25000);
  }catch(Exception e){
   error(e);
  }catch(LinkageError e){
   a.say("Rokid: chyba načtení SDK ("+e.getClass().getSimpleName()+").",false);
  }
 }

 interface Handler {void handle(String n,Object[] args);}

 void callback(String setter,Handler handler)throws Exception{
  for(Method m:link.getClass().getMethods()){
   if(!m.getName().equals(setter)||m.getParameterCount()!=1)continue;
   Class<?> cb=m.getParameterTypes()[0];
   Object p=Proxy.newProxyInstance(cb.getClassLoader(),new Class<?>[]{cb},
    (proxy,method,args)->{
     String name=method.getName();
     if(name.equals("hashCode"))return System.identityHashCode(proxy);
     if(name.equals("equals"))return proxy==args[0];
     if(name.equals("toString"))return setter;
     Object[] values=args==null?new Object[0]:args;
     a.runOnUiThread(()->handler.handle(name,values));
     return null;
    });
   m.invoke(link,p);
   callbacks.add(p);
   return;
  }
  throw new NoSuchMethodException(setter);
 }

 @SuppressWarnings({"unchecked","rawtypes"})
 void connect(String token)throws Exception{
  link=Class.forName("com.rokid.cxr.link.CXRLink")
   .getConstructor(android.content.Context.class).newInstance(a);
  Class<?> type=Class.forName("com.rokid.cxr.link.utils.CxrDefs$CXRSessionType"),
   session=Class.forName("com.rokid.cxr.link.utils.CxrDefs$CXRSession");
  Object kind=Enum.valueOf((Class)type,"CUSTOMVIEW"),s=null;
  for(Constructor<?> c:session.getConstructors()){
   try{
    if(c.getParameterCount()==1)s=c.newInstance(kind);
    else if(c.getParameterCount()==2)s=c.newInstance(kind,"");
    else if(c.getParameterCount()==4)s=c.newInstance(kind,null,2,null);
    if(s!=null)break;
   }catch(Exception ignored){}
  }
  if(s==null)throw new IllegalStateException("CXRSession konstruktor");
  call(link,"configCXRSession",s);
  callback("setCXRLinkCbk",(n,v)->{
   if(n.equals("onCXRLConnected"))service=Boolean.TRUE.equals(v[0]);
   else if(n.equals("onGlassBtConnected"))bluetooth=Boolean.TRUE.equals(v[0]);
   else return;
   if(!service||!bluetooth){
    scene=false;opening=false;pending=false;
   }else if(!opening&&!scene)open();
  });
  callback("setCXRCustomViewCbk",(n,v)->{
   if(n.equals("onCustomViewOpened")){
    opening=false;scene=true;
    a.say("Brýle potvrdily otevření displeje.",false);
   }else if(n.equals("onCustomViewClosed")||n.equals("onCustomViewError")){
    opening=false;scene=false;
    a.say("Displej Rokid uzavřen nebo chyba.",false);
   }
  });
  callback("setCXRImageCbk",(n,v)->{
   if(n.equals("onImageReceived")&&pending){
    pending=false;
    if(v.length>0&&v[0] instanceof byte[])
     a.acceptPhoto((byte[])v[0]);
    else a.say("Brýle nevrátily fotografii.",false);
   }else if(n.equals("onImageError")){
    pending=false;
    a.say("Brýle hlásí chybu fotografie.",false);
   }
  });
  Object r=call(link,"connect",token);
  a.say(Boolean.FALSE.equals(r)?
   "Rokid odmítl požadavek na připojení.":
   "Čekám na potvrzení připojení Rokid a Bluetooth.",false);
 }

 void open(){
  try{
   opening=true;
   JSONObject props=new JSONObject()
    .put("id","root")
    .put("layout_width","match_parent")
    .put("layout_height","match_parent")
    .put("orientation","vertical");
   JSONObject text=new JSONObject()
    .put("type","TextView")
    .put("props",new JSONObject()
     .put("id","answer")
     .put("layout_width","match_parent")
     .put("layout_height","wrap_content")
     .put("text","Moderní střecha AI")
     .put("textSize","18sp")
     .put("textColor","#00FF00"));
   JSONObject root=new JSONObject()
    .put("type","LinearLayout")
    .put("props",props)
    .put("children",new JSONArray().put(text));
   if(Boolean.FALSE.equals(call(link,"customViewOpen",root.toString())))
    throw new IllegalStateException("Displej odmítl otevření");
  }catch(Exception e){
   opening=false;error(e);
  }
 }

 void display(String s){
  if(!scene||link==null)return;
  try{
   String shortText=s.length()>250?s.substring(0,250)+"…":s;
   call(link,"customViewUpdate",new JSONArray().put(
    new JSONObject()
     .put("action","update")
     .put("id","answer")
     .put("props",new JSONObject().put("text",shortText))
   ).toString());
  }catch(Exception e){error(e);}
 }

 void capture(){
  if(!scene||link==null){
   a.say("Nejdříve autorizuj a otevři displej Rokid; alternativně načti fotku z Hi Rokid.",false);
   return;
  }
  if(pending)return;
  try{
   pending=true;
   int id=++captureId;
   if(Boolean.FALSE.equals(call(link,"takePhoto",1024,768,80)))
    throw new IllegalStateException("Požadavek zamítnut");
   new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(()->{
    if(pending&&captureId==id){
     pending=false;
     a.say("Brýle nepotvrdily fotografii včas.",false);
    }
   },20000);
  }catch(Exception e){
   pending=false;error(e);
  }
 }

 void close(){
  authorizing=false;
  authAttempt++;
  Object old=link;
  link=null;
  if(old!=null){
   try{if(scene)call(old,"customViewClose");}
   catch(Exception ignored){}
   try{call(old,"disconnect");}
   catch(Exception ignored){}
  }
  callbacks.clear();
  service=bluetooth=scene=opening=pending=false;
 }
}
