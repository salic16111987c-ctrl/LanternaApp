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
 TextView log; EditText host,key; LinearLayout layout;
 void line(String s){runOnUiThread(()->log.append(new java.text.SimpleDateFormat("HH:mm:ss",Locale.US).format(new Date())+" "+s+"\n"));}
 void button(String name,Runnable action){Button b=new Button(this);b.setText(name);layout.addView(b);b.setOnClickListener(v->action.run());}
 @Override public void onCreate(Bundle b){super.onCreate(b);getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
 ScrollView scroll=new ScrollView(this);layout=new LinearLayout(this);layout.setOrientation(1);layout.setPadding(24,48,24,24);scroll.addView(layout);setContentView(scroll);
 TextView title=new TextView(this);title.setText("TECH CELL LAB R01\nDiagnóstico TCP • porta 18765");title.setTextSize(24);layout.addView(title);
 host=new EditText(this);host.setHint("IP do servidor (IPv4 ou IPv6)");host.setSingleLine();layout.addView(host);
 key=new EditText(this);key.setHint("Código de teste do servidor");key.setSingleLine();layout.addView(key);
 button("IDENTIFICAR IPs",()->new Thread(()->addresses()).start());
 button("INICIAR SERVIDOR",()->startServer());
 button("ENCERRAR SERVIDOR",()->stopServer());
 button("TESTAR CONEXÃO",()->{String h=host.getText().toString().trim(), k=key.getText().toString().trim();new Thread(()->test(h,k)).start();});
 button("COMPARTILHAR RELATÓRIO",()->{Intent i=new Intent(Intent.ACTION_SEND);i.setType("text/plain");i.putExtra(Intent.EXTRA_TEXT,log.getText().toString());startActivity(Intent.createChooser(i,"Relatório R01"));});
 log=new TextView(this);log.setTextIsSelectable(true);layout.addView(log);line("Laboratório sem dados comerciais. TCP sem criptografia: somente teste fictício. Mantenha a tela aberta.");new Thread(()->addresses()).start();
 }
 void addresses(){try{for(NetworkInterface n:Collections.list(NetworkInterface.getNetworkInterfaces())){if(!n.isUp()||n.isLoopback())continue;for(InetAddress a:Collections.list(n.getInetAddresses()))line(n.getName()+" "+a.getHostAddress());}}catch(Exception e){line("IPs: "+e);}}
 void startServer(){if(!running.compareAndSet(false,true))return;byte[] r=new byte[12];new SecureRandom().nextBytes(r);token=android.util.Base64.encodeToString(r,android.util.Base64.NO_WRAP|android.util.Base64.URL_SAFE);key.setText(token);
 new Thread(()->{try(ServerSocket ss=new ServerSocket()){server=ss;ss.setReuseAddress(true);ss.bind(new InetSocketAddress(PORT));line("Servidor ativo na porta "+PORT+"; copie o código para o cliente.");while(running.get()){try(Socket s=ss.accept()){s.setSoTimeout(3000);DataInputStream in=new DataInputStream(s.getInputStream());DataOutputStream out=new DataOutputStream(s.getOutputStream());byte[] buf=new byte[64];int len=in.readUnsignedByte();if(len>64)continue;in.readFully(buf,0,len);String received=new String(buf,0,len,StandardCharsets.UTF_8);if(token.equals(received)){out.writeUTF("TECHCELL-R01-OK");out.flush();line("Teste recebido de "+s.getInetAddress().getHostAddress());}else line("Código incorreto");}catch(IOException e){if(running.get())line("Conexão: "+e.getClass().getSimpleName());}}}catch(Exception e){line("Servidor: "+e);}finally{running.set(false);server=null;}}).start();}
 void stopServer(){running.set(false);try{if(server!=null)server.close();}catch(IOException ignored){}line("Servidor encerrado");}
 void test(String h,String k){if(h.startsWith("[")&&h.endsWith("]"))h=h.substring(1,h.length()-1);byte[] bytes=k.getBytes(StandardCharsets.UTF_8);if(h.isEmpty()||bytes.length==0||bytes.length>64){line("Preencha IP e código.");return;}long start=android.os.SystemClock.elapsedRealtime();try(Socket s=new Socket()){s.connect(new InetSocketAddress(h,PORT),5000);s.setSoTimeout(5000);DataOutputStream out=new DataOutputStream(s.getOutputStream());out.writeByte(bytes.length);out.write(bytes);out.flush();String response=new DataInputStream(s.getInputStream()).readUTF();line(response.equals("TECHCELL-R01-OK")?"SUCESSO "+h+" em "+(android.os.SystemClock.elapsedRealtime()-start)+" ms":"Resposta inválida");}catch(Exception e){line("FALHA "+h+": "+e.getClass().getSimpleName()+" "+e.getMessage());}}
 @Override protected void onDestroy(){stopServer();super.onDestroy();}
}
