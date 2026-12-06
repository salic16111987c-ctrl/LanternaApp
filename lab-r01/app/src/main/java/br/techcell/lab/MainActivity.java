package br.techcell.lab;
import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.graphics.Color;
import android.widget.*;
import android.view.WindowManager;
import java.net.*;
import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends Activity {
 final int PORT=18765;
 final AtomicBoolean running=new AtomicBoolean(false);
 volatile ServerSocket server;
 volatile String token="";
 final StringBuilder report=new StringBuilder();
 final AtomicBoolean testing=new AtomicBoolean(false);
 final AtomicBoolean stable=new AtomicBoolean(false);
 final AtomicBoolean syncing=new AtomicBoolean(false);
 volatile boolean uiReady=false;
 volatile long lastConnectionLog=0;
 volatile String lastConnectionError="";
 volatile int consecutiveFailures=0;
 volatile boolean networkAvailable=true;
 volatile boolean lastQueueEmpty=false;
 android.database.sqlite.SQLiteOpenHelper db;
 android.net.ConnectivityManager connectivity;
 android.net.ConnectivityManager.NetworkCallback networkCallback;
 TextView log; EditText host,key; LinearLayout layout;
 android.content.SharedPreferences prefs;
 void saveSettings(){if(prefs!=null&&host!=null&&key!=null){boolean ok=prefs.edit().putString("host",host.getText().toString().trim()).putString("key",key.getText().toString().trim()).commit();line(ok?"CONFIGURAÇÕES GRAVADAS NO APARELHO":"ERRO AO GRAVAR CONFIGURAÇÕES");}}
 @Override protected void onPause(){if(prefs!=null&&host!=null&&key!=null){prefs.edit().putString("host",host.getText().toString().trim()).putString("key",key.getText().toString().trim()).commit();}super.onPause();}
 void remember(EditText field,String name){field.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence x,int st,int count,int after){}public void onTextChanged(CharSequence x,int st,int before,int count){prefs.edit().putString(name,x.toString()).apply();}public void afterTextChanged(android.text.Editable x){} });}
 void line(String s){String entry=new java.text.SimpleDateFormat("HH:mm:ss",Locale.US).format(new Date())+" "+s+"\n"; synchronized(report){report.append(entry);} runOnUiThread(()->{if(log!=null)log.append(entry);});}
 void button(String name,Runnable action){Button b=new Button(this);b.setText(name);layout.addView(b);b.setOnClickListener(v->action.run());}
 @Override public void onCreate(Bundle b){super.onCreate(b);getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
 initDatabase();prefs=getSharedPreferences("techcell_lab_r05_settings",MODE_PRIVATE);
 ScrollView scroll=new ScrollView(this);layout=new LinearLayout(this);layout.setOrientation(1);layout.setPadding(24,48,24,24);scroll.addView(layout);setContentView(scroll);
 TextView title=new TextView(this);title.setText("TECH CELL LAB R08\nCatálogo e vendas sincronizados (laboratório)");title.setTextSize(24);layout.addView(title);
 host=new EditText(this);host.setHint("IP do servidor (IPv4 ou IPv6)");host.setSingleLine();layout.addView(host);
 key=new EditText(this);key.setHint("Código de teste do servidor");key.setSingleLine();layout.addView(key);
 host.setText(prefs.getString("host",""));key.setText(prefs.getString("key",""));
 remember(host,"host");remember(key,"key");
 button("CONFIGURAR MASTER NESTE CELULAR",()->{prefs.edit().putString("role","master").apply();syncing.set(false);startServer();line("MODO MASTER: servidor automático ativado.");});
 button("CONFIGURAR CAIXA NESTE CELULAR",()->{prefs.edit().putString("role","caixa").apply();stopServer();saveSettings();startAutomaticSync();line("MODO CAIXA: sincronização automática ativada.");});
 button("SALVAR CONEXÃO",()->{saveSettings();startAutomaticSync();});
 button("IDENTIFICAR IPs",()->new Thread(()->addresses()).start());
 button("INICIAR SERVIDOR",()->startServer());
 button("ENCERRAR SERVIDOR",()->stopServer());
 button("TESTAR CONEXÃO",()->{saveSettings();String h=host.getText().toString().trim(), k=key.getText().toString().trim();new Thread(()->test(h,k)).start();});
 button("TESTE AUTOMÁTICO (10)",()->{String h=host.getText().toString().trim(),k=key.getText().toString().trim();if(!testing.compareAndSet(false,true))return;new Thread(()->{try{long sum=0,min=Long.MAX_VALUE,max=0;int ok=0;for(int j=1;j<=10;j++){line("Tentativa "+j+"/10");long ms=test(h,k);if(ms>=0){ok++;sum+=ms;min=Math.min(min,ms);max=Math.max(max,ms);}Thread.sleep(500);}line("RESUMO: "+ok+" sucessos, "+(10-ok)+" falhas"+(ok>0?"; mínimo "+min+" ms; média "+(sum/ok)+" ms; máximo "+max+" ms":""));}catch(InterruptedException e){Thread.currentThread().interrupt();}finally{testing.set(false);}}).start();});
 button("ESTABILIDADE 10 MIN (IPv6/TCP)",()->{String h=host.getText().toString().trim(),k=key.getText().toString().trim();if(!stable.compareAndSet(false,true)){line("Teste de estabilidade já em andamento.");return;}new Thread(()->stability(h,k)).start();});
 button("PARAR TESTE DE ESTABILIDADE",()->{stable.set(false);line("Parada solicitada.");});
 button("CRIAR 100 VENDAS FICTÍCIAS",()->new Thread(()->{createSales();runOnUiThread(()->startAutomaticSync());}).start());
 button("SINCRONIZAR FILA R04",()->{saveSettings();String h=host.getText().toString().trim(),k=key.getText().toString().trim();if(syncing.compareAndSet(false,true))new Thread(()->syncSales(h,k)).start();});
 button("PARAR SINCRONIZAÇÃO",()->{syncing.set(false);line("Pausa solicitada: pendências preservadas.");});
 button("CONSULTAR FILA LOCAL",()->new Thread(()->queueStatus()).start());
 button("CADASTRAR PRODUTO PARA SINCRONIZAR",()->showProductDialog());
 button("VER PRODUTOS RECEBIDOS",()->new Thread(()->showProducts()).start());
 button("SALVAR RELATÓRIO TXT",()->{Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.setType("text/plain");i.addCategory(Intent.CATEGORY_OPENABLE);i.putExtra(Intent.EXTRA_TITLE,"TECH_CELL_LAB_R05_"+System.currentTimeMillis()+".txt");startActivityForResult(i,22);});
 button("COPIAR RELATÓRIO COMPLETO",()->{android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);cm.setPrimaryClip(android.content.ClipData.newPlainText("Relatório",snapshot()));Toast.makeText(this,"Relatório copiado",Toast.LENGTH_SHORT).show();});
 button("COMPARTILHAR RELATÓRIO",()->{try{File f=new File(getCacheDir(),"report.txt");try(FileOutputStream o=new FileOutputStream(f)){o.write(snapshot().getBytes(StandardCharsets.UTF_8));}Intent i=new Intent(Intent.ACTION_SEND);i.setType("text/plain");i.putExtra(Intent.EXTRA_STREAM,android.net.Uri.parse("content://br.techcell.lab.report/report.txt"));i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivity(Intent.createChooser(i,"Relatório R04"));}catch(Exception e){line("Exportação: "+e);}});
 log=new TextView(this);log.setTextIsSelectable(true);layout.addView(log);uiReady=true;watchNetwork();line("R06: campos carregados: IPv6="+(!host.getText().toString().trim().isEmpty()?"PRESENTE":"AUSENTE")+"; código="+(!key.getText().toString().trim().isEmpty()?"PRESENTE":"AUSENTE"));line("Laboratório sem dados comerciais. TCP sem criptografia: somente teste fictício. Mantenha a tela aberta.");new Thread(()->addresses()).start();String role=prefs.getString("role","");if("master".equals(role)){startServer();line("MASTER: inicialização automática.");}else if("caixa".equals(role)){startAutomaticSync();line("CAIXA: sincronização automática.");}
 }
 String snapshot(){synchronized(report){return report.toString();}}
 @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==22&&result==RESULT_OK&&data!=null){try(OutputStream o=getContentResolver().openOutputStream(data.getData())){o.write(snapshot().getBytes(StandardCharsets.UTF_8));Toast.makeText(this,"Relatório salvo",Toast.LENGTH_SHORT).show();}catch(Exception e){line("Salvar: "+e);}}}
 void addresses(){try{for(NetworkInterface n:Collections.list(NetworkInterface.getNetworkInterfaces())){if(!n.isUp()||n.isLoopback())continue;for(InetAddress a:Collections.list(n.getInetAddresses()))line(n.getName()+" "+a.getHostAddress());}}catch(Exception e){line("IPs: "+e);}}
 void startServer(){saveSettings();if(!running.compareAndSet(false,true))return;token=prefs.getString("server_token","");if(token.isEmpty()){byte[] r=new byte[12];new SecureRandom().nextBytes(r);token=android.util.Base64.encodeToString(r,android.util.Base64.NO_WRAP|android.util.Base64.URL_SAFE);prefs.edit().putString("server_token",token).apply();}key.setText(token);
 new Thread(()->{try(ServerSocket ss=new ServerSocket()){server=ss;ss.setReuseAddress(true);ss.bind(new InetSocketAddress(PORT));line("Servidor ativo na porta "+PORT+"; copie o código para o cliente.");while(running.get()){try(Socket s=ss.accept()){s.setSoTimeout(3000);DataInputStream in=new DataInputStream(s.getInputStream());DataOutputStream out=new DataOutputStream(s.getOutputStream());byte[] buf=new byte[64];int len=in.readUnsignedByte();if(len==0){String received=in.readUTF();if(!token.equals(received)){out.writeUTF("AUTH_FAIL");out.flush();continue;}out.writeUTF("TECHCELL-R03-READY");out.flush();line("Sessão R03 iniciada: "+s.getInetAddress().getHostAddress());s.setSoTimeout(15000);while(running.get()){String ping;try{ping=in.readUTF();}catch(java.net.SocketTimeoutException e){line("Sessão sem mensagens por 15s");break;}catch(java.io.EOFException e){break;}if(ping.startsWith("PING:")){out.writeUTF("PONG:"+ping.substring(5));out.flush();continue;}
 if(ping.startsWith("PRODUCT:")){try{String payload=ping.substring(8);String[] fields=new String(android.util.Base64.decode(payload,android.util.Base64.NO_WRAP),StandardCharsets.UTF_8).split("\\|",-1);if(fields.length!=4||!fields[0].matches("[a-zA-Z0-9_-]{1,40}"))throw new IOException("Produto inválido");android.content.ContentValues v=new android.content.ContentValues();v.put("sku",fields[0]);v.put("description",fields[1]);v.put("price_cents",Long.parseLong(fields[2]));v.put("stock",Long.parseLong(fields[3]));db.getWritableDatabase().insertWithOnConflict("products",null,v,android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE);out.writeUTF("PRODUCT_ACK:"+fields[0]);out.flush();line("PRODUTO ATUALIZADO: "+fields[0]);}catch(Exception ex){out.writeUTF("PRODUCT_ERROR");out.flush();}continue;}
 if(ping.startsWith("SALE:")){String id=ping.substring(5);if(!id.matches("[a-f0-9-]{36}")){out.writeUTF("BAD_ID");out.flush();continue;}boolean fresh=receiveSale(id);out.writeUTF("ACK:"+id);out.flush();line((fresh?"RECEBIDA ":"DUPLICADA ")+id);continue;}
 break;}line("Sessão R03 encerrada");continue;}if(len>64)continue;in.readFully(buf,0,len);String received=new String(buf,0,len,StandardCharsets.UTF_8);if(token.equals(received)){out.writeUTF("TECHCELL-R01-OK");out.flush();line("Teste recebido de "+s.getInetAddress().getHostAddress());}else line("Código incorreto");}catch(IOException e){if(running.get())line("Conexão: "+e.getClass().getSimpleName());}}}catch(Exception e){line("Servidor: "+e);}finally{running.set(false);server=null;}}).start();}
 void stopServer(){running.set(false);try{if(server!=null)server.close();}catch(IOException ignored){}line("Servidor encerrado");}
 long test(String h,String k){if(h.startsWith("[")&&h.endsWith("]"))h=h.substring(1,h.length()-1);byte[] bytes=k.getBytes(StandardCharsets.UTF_8);if(h.isEmpty()||bytes.length==0||bytes.length>64){line("Preencha IP e código.");return -1;}long start=android.os.SystemClock.elapsedRealtime();try(Socket s=new Socket()){s.connect(new InetSocketAddress(h,PORT),5000);s.setSoTimeout(5000);DataOutputStream out=new DataOutputStream(s.getOutputStream());out.writeByte(bytes.length);out.write(bytes);out.flush();String response=new DataInputStream(s.getInputStream()).readUTF();long ms=android.os.SystemClock.elapsedRealtime()-start;boolean ok=response.equals("TECHCELL-R01-OK");line(ok?"SUCESSO "+h+" em "+ms+" ms":"Resposta inválida");return ok?ms:-1;}catch(Exception e){line("FALHA "+h+": "+e.getClass().getSimpleName()+" "+e.getMessage());return -1;}}

 void stability(String h,String k){
  if(h.startsWith("[")&&h.endsWith("]"))h=h.substring(1,h.length()-1);
  if(h.isEmpty()||k.isEmpty()){line("Informe IP e código antes de iniciar.");stable.set(false);return;}
  final long start=android.os.SystemClock.elapsedRealtime(),deadline=start+600000;
  int sent=0,received=0,disconnects=0,reconnects=0;long total=0,min=Long.MAX_VALUE,max=0;
  Socket socket=null;DataInputStream in=null;DataOutputStream out=null;
  line("R03 INÍCIO: 10 minutos, 1 mensagem/5s, TCP persistente. Apenas dados fictícios.");
  try{
   while(stable.get()&&android.os.SystemClock.elapsedRealtime()<deadline){
    if(socket==null){
     try{
      socket=new Socket();socket.connect(new InetSocketAddress(h,PORT),5000);socket.setSoTimeout(10000);
      in=new DataInputStream(socket.getInputStream());out=new DataOutputStream(socket.getOutputStream());
      out.writeByte(0);out.writeUTF(k);out.flush();
      if(!"TECHCELL-R03-READY".equals(in.readUTF()))throw new IOException("Servidor não reconhece protocolo R03/código");
      if(disconnects>0)reconnects++;
      line("SESSÃO TCP CONECTADA");
     }catch(Exception e){line("CONEXÃO FALHOU: "+e.getClass().getSimpleName()+" "+e.getMessage());if(socket!=null)try{socket.close();}catch(Exception ignored){}socket=null;in=null;out=null;disconnects++;Thread.sleep(5000);continue;}
    }
    long t=android.os.SystemClock.elapsedRealtime();int seq=++sent;
    try{
     out.writeUTF("PING:"+seq);out.flush();
     String answer=in.readUTF();long ms=android.os.SystemClock.elapsedRealtime()-t;
     if(!answer.equals("PONG:"+seq))throw new IOException("Resposta inesperada: "+answer);
     received++;total+=ms;min=Math.min(min,ms);max=Math.max(max,ms);
     line("OK "+seq+" RTT="+ms+" ms");
    }catch(Exception e){
     line("DESCONECTOU na mensagem "+seq+": "+e.getClass().getSimpleName()+" "+e.getMessage());
     disconnects++;try{socket.close();}catch(Exception ignored){}socket=null;in=null;out=null;
    }
    long remaining=5000-(android.os.SystemClock.elapsedRealtime()-t);
    if(remaining>0)Thread.sleep(Math.min(remaining,Math.max(0,deadline-android.os.SystemClock.elapsedRealtime())));
   }
  }catch(InterruptedException e){Thread.currentThread().interrupt();}
  finally{
   if(socket!=null)try{socket.close();}catch(Exception ignored){}
   long elapsed=(android.os.SystemClock.elapsedRealtime()-start)/1000;
   line("R03 RESUMO: duração="+elapsed+"s; enviadas="+sent+"; confirmadas="+received+"; falhas="+(sent-received)+"; desconexões/tentativas falhas="+disconnects+"; reconexões="+reconnects+(received>0?"; RTT mínimo="+min+"ms; médio="+(total/received)+"ms; máximo="+max+"ms":""));
   stable.set(false);
  }
 }

 void initDatabase(){
  db=new android.database.sqlite.SQLiteOpenHelper(this,"techcell_lab_r04.db",null,2){
   public void onCreate(android.database.sqlite.SQLiteDatabase d){
    d.execSQL("CREATE TABLE outbound(id TEXT PRIMARY KEY, state INTEGER NOT NULL DEFAULT 0)");
    d.execSQL("CREATE TABLE inbound(id TEXT PRIMARY KEY, received_at INTEGER NOT NULL)");
    d.execSQL("CREATE TABLE products(sku TEXT PRIMARY KEY, description TEXT NOT NULL, price_cents INTEGER NOT NULL, stock INTEGER NOT NULL)");
    d.execSQL("CREATE TABLE product_outbound(sku TEXT PRIMARY KEY, payload TEXT NOT NULL, state INTEGER NOT NULL DEFAULT 0)");
   }
   public void onUpgrade(android.database.sqlite.SQLiteDatabase d,int a,int b){if(a<2){d.execSQL("CREATE TABLE IF NOT EXISTS products(sku TEXT PRIMARY KEY, description TEXT NOT NULL, price_cents INTEGER NOT NULL, stock INTEGER NOT NULL)");d.execSQL("CREATE TABLE IF NOT EXISTS product_outbound(sku TEXT PRIMARY KEY, payload TEXT NOT NULL, state INTEGER NOT NULL DEFAULT 0)");}}
  };
 }
 void startAutomaticSync(){if(!"caixa".equals(prefs.getString("role","")))return;String h=host.getText().toString().trim(),k=key.getText().toString().trim();if(h.isEmpty()||k.isEmpty()){line("CAIXA: falta configurar endereço/código do Master uma vez.");return;}if(syncing.compareAndSet(false,true))new Thread(()->syncSales(h,k)).start();}
 void watchNetwork(){
  connectivity=(android.net.ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
  if(connectivity==null)return;
  networkCallback=new android.net.ConnectivityManager.NetworkCallback(){
   public void onAvailable(android.net.Network n){networkAvailable=true;line("REDE DISPONÍVEL: "+n);if(uiReady)runOnUiThread(()->startAutomaticSync());}
   public void onLost(android.net.Network n){networkAvailable=false;line("REDE PERDIDA: "+n);}
   public void onCapabilitiesChanged(android.net.Network n,android.net.NetworkCapabilities c){
    String type=c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)?"Wi-Fi":c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)?"Móvel":"Outra";
    line("REDE ATIVA: "+type+" "+n);
   }
  };
  try{connectivity.registerDefaultNetworkCallback(networkCallback);}catch(Exception e){line("Monitor de rede: "+e);}
 }
 boolean receiveSale(String id){
  android.database.sqlite.SQLiteDatabase d=db.getWritableDatabase();
  android.content.ContentValues v=new android.content.ContentValues();v.put("id",id);v.put("received_at",System.currentTimeMillis());
  return d.insertWithOnConflict("inbound",null,v,android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE)!=-1;
 }
 void createSales(){
  android.database.sqlite.SQLiteDatabase d=db.getWritableDatabase();d.beginTransaction();int count=0;
  try{for(int i=0;i<100;i++){android.content.ContentValues v=new android.content.ContentValues();v.put("id",java.util.UUID.randomUUID().toString());v.put("state",0);if(d.insert("outbound",null,v)!=-1)count++;}d.setTransactionSuccessful();}
  finally{d.endTransaction();}
  line("R04: "+count+" vendas fictícias criadas e gravadas localmente.");queueStatus();
 }
 String nextSale(){
  android.database.Cursor c=db.getReadableDatabase().rawQuery("SELECT id FROM outbound WHERE state=0 ORDER BY rowid LIMIT 1",null);
  try{return c.moveToFirst()?c.getString(0):null;}finally{c.close();}
 }
 void markAck(String id){android.content.ContentValues v=new android.content.ContentValues();v.put("state",1);db.getWritableDatabase().update("outbound",v,"id=?",new String[]{id});}
 int count(String table,String condition){
  android.database.Cursor c=db.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM "+table+(condition.isEmpty()?"":" WHERE "+condition),null);
  try{c.moveToFirst();return c.getInt(0);}finally{c.close();}
 }
 void queueStatus(){line("FILA R04: pendentes="+count("outbound","state=0")+"; confirmadas="+count("outbound","state=1")+"; únicas recebidas neste aparelho="+count("inbound",""));}
 String nextProduct(){android.database.Cursor cur=db.getReadableDatabase().rawQuery("SELECT sku,payload FROM product_outbound WHERE state=0 ORDER BY rowid LIMIT 1",null);try{return cur.moveToFirst()?cur.getString(0)+"|"+cur.getString(1):null;}finally{cur.close();}}
 void showProductDialog(){LinearLayout l=new LinearLayout(this);l.setOrientation(1);EditText sku=new EditText(this),desc=new EditText(this),price=new EditText(this),stock=new EditText(this);sku.setHint("Código SKU");desc.setHint("Descrição");price.setHint("Preço em centavos");stock.setHint("Estoque (unidades)");price.setInputType(2);stock.setInputType(2);for(EditText e:new EditText[]{sku,desc,price,stock})l.addView(e);new android.app.AlertDialog.Builder(this).setTitle("Cadastrar produto no Caixa").setView(l).setPositiveButton("SALVAR",(dialog,which)->{try{String s=sku.getText().toString().trim(),d=desc.getText().toString().trim();if(!s.matches("[a-zA-Z0-9_-]{1,40}")||d.isEmpty()||d.contains("|"))throw new IllegalArgumentException("SKU ou descrição inválidos");long pc=Long.parseLong(price.getText().toString()),st=Long.parseLong(stock.getText().toString());if(pc<0||st<0)throw new IllegalArgumentException("Valores negativos");String payload=android.util.Base64.encodeToString((s+"|"+d+"|"+pc+"|"+st).getBytes(StandardCharsets.UTF_8),android.util.Base64.NO_WRAP);android.content.ContentValues v=new android.content.ContentValues();v.put("sku",s);v.put("description",d);v.put("price_cents",pc);v.put("stock",st);db.getWritableDatabase().insertWithOnConflict("products",null,v,android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE);android.content.ContentValues q=new android.content.ContentValues();q.put("sku",s);q.put("payload",payload);q.put("state",0);db.getWritableDatabase().insertWithOnConflict("product_outbound",null,q,android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE);line("PRODUTO NA FILA: "+s);startAutomaticSync();}catch(Exception ex){line("ERRO AO CADASTRAR: "+ex.getMessage());}}).setNegativeButton("CANCELAR",null).show();}
 void showProducts(){android.database.Cursor cur=db.getReadableDatabase().rawQuery("SELECT sku,description,price_cents,stock FROM products ORDER BY sku LIMIT 100",null);try{line("CATÁLOGO LOCAL:");while(cur.moveToNext())line(cur.getString(0)+" | "+cur.getString(1)+" | R$ "+String.format(Locale.US,"%.2f",cur.getLong(2)/100.0)+" | estoque "+cur.getLong(3));}finally{cur.close();}}
 void syncSales(String h,String k){
  if(h.startsWith("[")&&h.endsWith("]"))h=h.substring(1,h.length()-1);
  if(h.isEmpty()||k.isEmpty()){line("Preencha IP e código.");syncing.set(false);return;}
  int attempts=0,acks=0;
  try{
   while(syncing.get()){
    if(nextSale()==null&&nextProduct()==null){if(!lastQueueEmpty){line("SINCRONIZAÇÃO EM DIA: fila concluída.");lastQueueEmpty=true;}Thread.sleep(2000);continue;}lastQueueEmpty=false;
    try(Socket socket=new Socket()){
     socket.connect(new InetSocketAddress(h,PORT),5000);socket.setSoTimeout(10000);
     DataInputStream in=new DataInputStream(socket.getInputStream());DataOutputStream out=new DataOutputStream(socket.getOutputStream());
     out.writeByte(0);out.writeUTF(k);out.flush();
     if(!"TECHCELL-R03-READY".equals(in.readUTF()))throw new IOException("Autenticação/protocolo inválido");
     line("CONECTADO AO MASTER: enviando vendas pendentes.");lastConnectionError="";consecutiveFailures=0;
     while(syncing.get()){
      String product=nextProduct();if(product!=null){String[] item=product.split("\\|",2);out.writeUTF("PRODUCT:"+item[1]);out.flush();String ack=in.readUTF();if(!ack.equals("PRODUCT_ACK:"+item[0]))throw new IOException("ACK de produto inválido");android.content.ContentValues pv=new android.content.ContentValues();pv.put("state",1);db.getWritableDatabase().update("product_outbound",pv,"sku=?",new String[]{item[0]});line("PRODUTO SINCRONIZADO: "+item[0]);continue;}
      String id=nextSale();if(id==null)break;
      attempts++;out.writeUTF("SALE:"+id);out.flush();
      String response=in.readUTF();
      if(!response.equals("ACK:"+id))throw new IOException("ACK inválido: "+response);
      markAck(id);acks++;if(acks%25==0)line("SINCRONIZADAS: "+acks+" vendas nesta sessão.");
      Thread.sleep(100);
     }
    }catch(Exception e){String error=e.getClass().getSimpleName();consecutiveFailures++;long now=android.os.SystemClock.elapsedRealtime();if(!error.equals(lastConnectionError)||now-lastConnectionLog>30000){line("AGUARDANDO CONEXÃO: "+error+"; vendas preservadas.");lastConnectionLog=now;lastConnectionError=error;}if(consecutiveFailures==3)line("DIAGNÓSTICO: Master inacessível pela rede atual. Confira se o servidor está ativo; a operadora pode bloquear conexões diretas.");if(syncing.get())Thread.sleep(Math.min(30000,3000L*consecutiveFailures));}
   }
  }catch(InterruptedException e){Thread.currentThread().interrupt();}
  finally{syncing.set(false);line("R07 RESUMO: tentativas="+attempts+"; ACKs="+acks);queueStatus();}
 }
 @Override protected void onDestroy(){stable.set(false);syncing.set(false);if(connectivity!=null&&networkCallback!=null)try{connectivity.unregisterNetworkCallback(networkCallback);}catch(Exception ignored){}stopServer();if(db!=null)db.close();super.onDestroy();}
}
