package cz.modernistrecha.ai;
import android.app.*; import android.os.*; import android.content.*; import android.content.pm.PackageManager; import android.database.Cursor; import android.graphics.*; import android.net.Uri; import android.provider.CalendarContract; import android.speech.RecognizerIntent; import android.speech.tts.TextToSpeech; import android.util.Base64; import android.widget.*; import android.view.*;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.*; import java.io.*; import java.net.*; import java.nio.charset.StandardCharsets; import java.time.*; import java.util.*; import java.util.concurrent.*;
public class MainActivity extends Activity {
 LinearLayout panel; EditText input, job, endpoint, secret; TextView output; ImageView preview; TextToSpeech tts; boolean speechReady=false; byte[] photo; RokidBridge rokid; ExecutorService executor=Executors.newSingleThreadExecutor(); String mode="ai"; boolean paused=false; private static final int PERMISSIONS_REQUEST=41;
 private static final String TOKEN_KEY_ALIAS="modernistrecha_server_token_v1";
 private static final String TOKEN_CIPHERTEXT="server_token_ciphertext_v1";
 private static final String TOKEN_IV="server_token_iv_v1";
 @Override public void onCreate(Bundle b){super.onCreate(b); getWindow().setStatusBarColor(0xff12392d); getWindow().setNavigationBarColor(0xff12392d);
 ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true); panel=new LinearLayout(this); panel.setOrientation(1); panel.setPadding(24,40,24,32); panel.setBackgroundColor(0xff14231e); scroll.addView(panel); setContentView(scroll);
 label("MODERNÍ STŘECHA / AI",26); label("Pracovní asistent • verze 0.2",16); job=field("Zakázka / adresa", ""); input=field("Dotaz, text deníku nebo e-mailu", ""); input.setMinLines(3); output=label("Připraveno. Nejprve nastav server a připoj brýle.",17);
 button("Mluvit česky → AI",()->listen("ai")); button("Pauza / pokračovat",()->togglePause()); button("Zkontrolovat oprávnění",()->requestEssentialPermissions()); button("Odeslat dotaz AI",()->ask(false)); button("Připojit brýle Rokid (experimentální)",()->rokid.authorize()); button("Vyfotit brýlemi",()->rokid.capture()); button("Zvolit fotku z telefonu / Hi Rokid",()->pickPhoto()); preview=new ImageView(this); preview.setAdjustViewBounds(true); panel.addView(preview); button("Uložit fotografii k zakázce",()->savePhoto()); button("Analyzovat fotku pomocí AI",()->ask(true));
 label("Stavební deník",21); button("Nadiktovat záznam",()->listen("diary")); button("Uložit text do deníku",()->saveDiary()); button("Zobrazit deník zakázky",()->showDiary()); button("Exportovat deník TXT",()->exportDiary());
 label("Kalendář a Gmail",21); button("Dnešní události – Moderní střecha",()->calendar()); button("Přidat událost do kalendáře",()->addEvent()); button("Načíst nepřečtené e-maily",()->request("/mail",new JSONObject(),false)); button("Připravit e-mail v Gmailu",()->draft());
 label("Připojení k soukromému serveru",21); endpoint=field("https://tvuj-server.example",getPreferences(0).getString("server","")); secret=field("Přístupový token serveru", ""); secret.setInputType(129); secret.setSaveEnabled(false);
 if(Build.VERSION.SDK_INT>=26)secret.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
 button("Uložit adresu a přístupový token",()->saveServerSettings());
 restoreServerToken();
 requestEssentialPermissions();
  tts=new TextToSpeech(this,status->{if(status==TextToSpeech.SUCCESS){int r=tts.setLanguage(new Locale("cs","CZ")); speechReady=r>=0;}}); rokid=new RokidBridge(this);
 }
 // The encryption key stays in Android Keystore. Only ciphertext and IV are persisted.
 private SecretKey tokenKey(boolean create) throws Exception {
  KeyStore ks=KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
  if(ks.containsAlias(TOKEN_KEY_ALIAS)){
   java.security.Key key=ks.getKey(TOKEN_KEY_ALIAS,null);
   if(!(key instanceof SecretKey))throw new IOException("Neplatný šifrovací klíč.");
   return (SecretKey)key;
  }
  if(!create)throw new IOException("Šifrovací klíč není dostupný.");
  KeyGenerator kg=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
  kg.init(new KeyGenParameterSpec.Builder(TOKEN_KEY_ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
  return kg.generateKey();
 }
 private void saveServerSettings(){
  String base=endpoint.getText().toString().trim().replaceAll("/+$", "");
  String token=secret.getText().toString().trim();
  try{
   URI uri=new URI(base);
   if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null||uri.getRawUserInfo()!=null||uri.getRawQuery()!=null||uri.getRawFragment()!=null)throw new IllegalArgumentException();
  }catch(Exception e){say("Zadej platnou HTTPS adresu serveru bez přihlašovacích údajů, parametrů a fragmentu.",false);return;}
  if(token.isEmpty()){say("Zadej přístupový token serveru.",false);return;}
  try{
   Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
   cipher.init(Cipher.ENCRYPT_MODE,tokenKey(true));
   cipher.updateAAD(base.getBytes(StandardCharsets.UTF_8));
   byte[] encrypted=cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
   boolean saved=getPreferences(0).edit().putString("server",base)
    .putString(TOKEN_CIPHERTEXT,Base64.encodeToString(encrypted,Base64.NO_WRAP))
    .putString(TOKEN_IV,Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP)).commit();
   if(!saved)throw new IOException("Nastavení se nepodařilo zapsat.");
   endpoint.setText(base);
   say("Adresa a token byly bezpečně uloženy. Můžeš otestovat AI.",false);
  }catch(Exception e){say("Nastavení se nepodařilo bezpečně uložit. Zkus to znovu.",false);}
 }
 private void restoreServerToken(){
  SharedPreferences prefs=getPreferences(0);
  String encrypted=prefs.getString(TOKEN_CIPHERTEXT,null);
  String iv=prefs.getString(TOKEN_IV,null);
  if(encrypted==null&&iv==null)return;
  try{
   if(encrypted==null||iv==null)throw new IOException("Neúplné nastavení.");
   String base=prefs.getString("server", "");
   Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
   cipher.init(Cipher.DECRYPT_MODE,tokenKey(false),new GCMParameterSpec(128,Base64.decode(iv,Base64.NO_WRAP)));
   cipher.updateAAD(base.getBytes(StandardCharsets.UTF_8));
   String token=new String(cipher.doFinal(Base64.decode(encrypted,Base64.NO_WRAP)),StandardCharsets.UTF_8);
   if(token.isEmpty())throw new IOException("Prázdný token.");
   secret.setText(token);
   output.setText("Připraveno. Nastavení serveru načteno. Připojení ověříš dotazem AI.");
  }catch(Exception e){secret.setText("");output.setText("Uložený token nelze načíst. Zadej jej znovu a ulož nastavení.");}
 }

 void requestEssentialPermissions(){
  ArrayList<String> missing=new ArrayList<>();
  String[] required={android.Manifest.permission.RECORD_AUDIO,android.Manifest.permission.CAMERA};
  for(String p:required)if(checkSelfPermission(p)!=PackageManager.PERMISSION_GRANTED)missing.add(p);
  if(Build.VERSION.SDK_INT>=31&&checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)
   missing.add(android.Manifest.permission.BLUETOOTH_CONNECT);
  if(!missing.isEmpty())requestPermissions(missing.toArray(new String[0]),PERMISSIONS_REQUEST);
 }
 void togglePause(){
  paused=!paused;
  if(paused&&tts!=null)tts.stop();
  say(paused?"Hlasový asistent pozastaven.":"Hlasový asistent znovu aktivní.",false);
 }
 @Override public boolean onKeyDown(int keyCode,KeyEvent event){
  if(keyCode==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||keyCode==KeyEvent.KEYCODE_HEADSETHOOK){
   if(event.getRepeatCount()==0)togglePause();
   return true;
  }
  return super.onKeyDown(keyCode,event);
 }
 TextView label(String s,int size){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(0xffecfff4);t.setPadding(0,12,0,12);panel.addView(t);return t;}
 EditText field(String hint,String value){EditText e=new EditText(this);e.setHint(hint);e.setText(value);panel.addView(e);return e;}
 void button(String s,Runnable r){Button b=new Button(this); b.setText(s); b.setAllCaps(false); panel.addView(b);b.setOnClickListener(v->{try{r.run();}catch(Exception ex){say("Chyba: "+ex.getMessage(),false);}});}
 void say(String s,boolean speak){runOnUiThread(()->{output.setText(s); if(speak&&!paused&&speechReady)tts.speak(s,TextToSpeech.QUEUE_FLUSH,null,"answer"); if(speak&&!paused&&rokid!=null)rokid.display(s);});}
 void listen(String m){if(paused){say("Asistent je pozastaven. Stiskni Pauza / pokračovat.",false);return;}mode=m; Intent i=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);i.putExtra(RecognizerIntent.EXTRA_LANGUAGE,"cs-CZ");startActivityForResult(i,10);}
 void pickPhoto(){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("image/*");i.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,11);}
 @Override protected void onActivityResult(int r,int c,Intent d){super.onActivityResult(r,c,d);if(r==RokidBridge.AUTH){rokid.authResult(c,d);return;}if(c!=RESULT_OK||d==null)return;try{if(r==10){ArrayList<String> a=d.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);if(a!=null&&!a.isEmpty()){input.setText(a.get(0));if(mode.equals("diary"))say("Zkontroluj text a stiskni Uložit text do deníku.",false);else ask(false);}}else if(r==11){try(InputStream in=getContentResolver().openInputStream(d.getData())){if(in==null)throw new IOException("Soubor nelze otevřít");byte[] data=in.readNBytes(15000001);if(data.length>15000000)throw new IOException("Fotografie je příliš velká");acceptPhoto(data);}}}catch(Exception e){say(e.toString(),false);}}
 void acceptPhoto(byte[] data){try{BitmapFactory.Options opt=new BitmapFactory.Options();opt.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(data,0,data.length,opt);if(opt.outWidth<1||opt.outHeight<1)throw new IOException("Neplatná fotografie");opt.inSampleSize=1;while(Math.max(opt.outWidth,opt.outHeight)/opt.inSampleSize>1800)opt.inSampleSize*=2;opt.inJustDecodeBounds=false;Bitmap bm=BitmapFactory.decodeByteArray(data,0,data.length,opt);if(bm==null)throw new IOException("Neplatná fotografie");ByteArrayOutputStream out=new ByteArrayOutputStream();bm.compress(Bitmap.CompressFormat.JPEG,85,out);photo=out.toByteArray();runOnUiThread(()->{preview.setImageBitmap(bm);say("Fotografie načtena. Můžeš ji uložit nebo analyzovat.",false);});}catch(Exception e){say(e.toString(),false);}}
 File jobDir() throws IOException{String j=job.getText().toString().trim();if(j.isEmpty())throw new IOException("Nejprve zadej název zakázky.");String id=Base64.encodeToString(j.getBytes(StandardCharsets.UTF_8),Base64.URL_SAFE|Base64.NO_WRAP|Base64.NO_PADDING);if(id.length()>180)throw new IOException("Název zakázky je příliš dlouhý");File f=new File(getFilesDir(),"jobs/"+id);if(!f.isDirectory()&&!f.mkdirs())throw new IOException("Nelze vytvořit složku");return f;}
 void savePhoto(){try{if(photo==null)throw new IOException("Nejprve vyber fotografii");File f=new File(jobDir(),"foto-"+UUID.randomUUID()+".jpg");try(FileOutputStream o=new FileOutputStream(f)){o.write(photo);}say("Fotografie uložena: "+f.getName(),false);}catch(Exception e){say(e.getMessage(),false);}}
 void saveDiary(){try{String s=input.getText().toString().trim();if(s.isEmpty())throw new IOException("Zadej text deníku");try(FileOutputStream o=new FileOutputStream(new File(jobDir(),"denik.txt"),true)){o.write((ZonedDateTime.now()+"\n"+s+"\n\n").getBytes(StandardCharsets.UTF_8));}say("Záznam uložen do telefonu.",true);}catch(Exception e){say(e.getMessage(),false);}}
 String diary() throws IOException{File f=new File(jobDir(),"denik.txt");if(!f.exists())return "Deník je prázdný.";try(FileInputStream in=new FileInputStream(f)){return new String(in.readAllBytes(),StandardCharsets.UTF_8);}}
 void showDiary(){try{say(diary(),false);}catch(Exception e){say(e.getMessage(),false);}}
 void exportDiary(){try{Intent i=new Intent(Intent.ACTION_SEND);i.setType("text/plain");i.putExtra(Intent.EXTRA_TEXT,job.getText()+"\n"+diary());startActivity(Intent.createChooser(i,"Export deníku"));}catch(Exception e){say(e.getMessage(),false);}}
 void calendar(){if(checkSelfPermission(android.Manifest.permission.READ_CALENDAR)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{android.Manifest.permission.READ_CALENDAR},12);return;}try{ZonedDateTime day=LocalDate.now().atStartOfDay(ZoneId.systemDefault());long start=day.toInstant().toEpochMilli(),end=day.plusDays(1).toInstant().toEpochMilli();Uri.Builder b=CalendarContract.Instances.CONTENT_URI.buildUpon();ContentUris.appendId(b,start);ContentUris.appendId(b,end);StringBuilder result=new StringBuilder();try(Cursor c=getContentResolver().query(b.build(),new String[]{"title","begin","calendar_displayName"},null,null,"begin ASC")){if(c!=null)while(c.moveToNext()){String name=c.getString(2);if(name!=null&&name.equalsIgnoreCase("Moderní střecha"))result.append(Instant.ofEpochMilli(c.getLong(1)).atZone(ZoneId.systemDefault()).toLocalTime()).append(" – ").append(c.getString(0)).append('\n');}}say(result.length()==0?"Žádné dnešní události v synchronizovaném kalendáři Moderní střecha. Ověř název a synchronizaci.":result.toString(),true);}catch(Exception e){say(e.getMessage(),false);}}
 @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==12&&g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED)calendar(); if(r==PERMISSIONS_REQUEST){boolean ok=true;for(int v:g)if(v!=PackageManager.PERMISSION_GRANTED)ok=false;say(ok?"Základní oprávnění povolena.":"Některá oprávnění nebyla udělena. Můžeš je později povolit v nastavení.",false);}}
 void addEvent(){Intent i=new Intent(Intent.ACTION_INSERT,CalendarContract.Events.CONTENT_URI);i.putExtra(CalendarContract.Events.TITLE,input.getText().toString());i.putExtra(CalendarContract.Events.EVENT_LOCATION,job.getText().toString());startActivity(i);}
 void draft(){EditText to=new EditText(this);to.setHint("E-mail příjemce");new AlertDialog.Builder(this).setTitle("Příjemce e-mailu").setView(to).setPositiveButton("Otevřít koncept",(d,w)->{try{Intent i=new Intent(Intent.ACTION_SENDTO,Uri.parse("mailto:"+Uri.encode(to.getText().toString(),"@")));i.putExtra(Intent.EXTRA_SUBJECT,"Moderní střecha – "+job.getText());i.putExtra(Intent.EXTRA_TEXT,input.getText().toString());startActivity(i);}catch(Exception e){say(e.getMessage(),false);}}).setNegativeButton("Zrušit",null).show();}
 void ask(boolean image){if(paused){say("Asistent je pozastaven.",false);return;}try{JSONObject j=new JSONObject();j.put("text",input.getText().toString().trim());j.put("job",job.getText().toString());if(image){if(photo==null)throw new IOException("Nejprve načti fotografii");j.put("image",Base64.encodeToString(photo,Base64.NO_WRAP));}else if(j.getString("text").isEmpty())throw new IOException("Zadej dotaz");request("/ask",j,true);}catch(Exception e){say(e.getMessage(),false);}}
 void request(String path,JSONObject data,boolean speak){String base=endpoint.getText().toString().trim().replaceAll("/+$", ""), token=secret.getText().toString().trim();if(!base.startsWith("https://")||token.isEmpty()){say("Nastav HTTPS server a přístupový token.",false);return;}say("Odesílám požadavek…",false);executor.execute(()->{HttpURLConnection c=null;try{c=(HttpURLConnection)new URL(base+path).openConnection();c.setInstanceFollowRedirects(false);c.setConnectTimeout(15000);c.setReadTimeout(90000);c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");c.setRequestProperty("Authorization","Bearer "+token);try(OutputStream o=c.getOutputStream()){o.write(data.toString().getBytes(StandardCharsets.UTF_8));}int code=c.getResponseCode();if(code!=200)throw new IOException("Server HTTP "+code);try(InputStream in=c.getInputStream()){String s=new String(in.readNBytes(200000),StandardCharsets.UTF_8);say(new JSONObject(s).getString("text"),speak);}}catch(Exception e){say("Server: "+e.getMessage(),false);}finally{if(c!=null)c.disconnect();}});}
 @Override protected void onDestroy(){if(rokid!=null)rokid.close();if(tts!=null)tts.shutdown();executor.shutdownNow();super.onDestroy();}
}
