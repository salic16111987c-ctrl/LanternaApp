package com.techcell.caixadaloja;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** Experimental relay. All payloads encrypted before leaving the device. */
public final class TechCellOwnRelay {
    private static final String PREF="techcell_own_relay_r72";
    private static final int LIMIT=2*1024*1024;
    private static final SecureRandom RNG=new SecureRandom();
    private static volatile Context app;
    private static final ThreadLocal<Config> PROBE=new ThreadLocal<>();
    private TechCellOwnRelay(){}
    public static void init(Context c){app=c.getApplicationContext();}
    public static final class Config {
        public final String url,secret;
        Config(String url,String secret){this.url=url;this.secret=secret;}
    }
    private static SharedPreferences prefs(){return app.getSharedPreferences(PREF,Context.MODE_PRIVATE);}
    public static String url(){return app==null?"":prefs().getString("url","");}
    public static String secret(){return app==null?"":prefs().getString("secret","");}
    public static boolean enabled(){return app!=null&&prefs().getBoolean("enabled",false);}
    public static String newSecret(){byte[] a=new byte[32];RNG.nextBytes(a);return hex(a);}
    public static Config validate(String url,String secret) throws Exception {
        URI uri=new URI(url.trim());
        if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null||
            uri.getQuery()!=null||uri.getFragment()!=null||!(uri.getPath().isEmpty()||"/".equals(uri.getPath())))
            throw new IOException("Informe a URL HTTPS da ponte, sem caminho.");
        if(!secret.matches("[0-9a-fA-F]{64}"))throw new IOException("Chave deve conter 64 caracteres hexadecimais.");
        return new Config(uri.toString().replaceAll("/+$",""),secret.toLowerCase(java.util.Locale.ROOT));
    }
    public static void save(Config c){if(!prefs().edit().putString("url",c.url).putString("secret",c.secret).putBoolean("enabled",true).commit())throw new IllegalStateException("Não foi possível gravar a configuração.");}
    public static void disable(){prefs().edit().putBoolean("enabled",false).commit();}
    public static void beginProbe(Config c){PROBE.set(c);}
    public static void endProbe(){PROBE.remove();}
    public static boolean clientActive(){return enabled()||PROBE.get()!=null;}
    private static Config current() throws Exception {Config probe=PROBE.get();return probe!=null?probe:validate(url(),secret());}
    private static String hex(byte[] a){StringBuilder b=new StringBuilder();for(byte x:a)b.append(String.format(java.util.Locale.ROOT,"%02x",x&255));return b.toString();}
    private static byte[] unhex(String x){byte[] b=new byte[x.length()/2];for(int i=0;i<b.length;i++)b[i]=(byte)Integer.parseInt(x.substring(i*2,i*2+2),16);return b;}
    private static byte[] derive(Config c,String label)throws Exception{Mac m=Mac.getInstance("HmacSHA256");m.init(new SecretKeySpec(unhex(c.secret),"HmacSHA256"));return m.doFinal(("techcell-r72:"+label).getBytes(StandardCharsets.UTF_8));}
    private static String seal(Config c,String id,String dir,String text)throws Exception{
        byte[] iv=new byte[12];RNG.nextBytes(iv);Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(derive(c,"payload"),"AES"),new GCMParameterSpec(128,iv));
        cipher.updateAAD((id+":"+dir).getBytes(StandardCharsets.UTF_8));
        byte[] encrypted=cipher.doFinal(text.getBytes(StandardCharsets.UTF_8));
        byte[] all=new byte[iv.length+encrypted.length];System.arraycopy(iv,0,all,0,iv.length);System.arraycopy(encrypted,0,all,iv.length,encrypted.length);
        return Base64.encodeToString(all,Base64.NO_WRAP);
    }
    private static String open(Config c,String id,String dir,String box)throws Exception{
        if(box.length()>LIMIT)throw new IOException("Envelope excede limite.");
        byte[] a=Base64.decode(box,Base64.NO_WRAP);if(a.length<28)throw new IOException("Envelope inválido.");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(derive(c,"payload"),"AES"),new GCMParameterSpec(128,a,0,12));
        cipher.updateAAD((id+":"+dir).getBytes(StandardCharsets.UTF_8));
        return new String(cipher.doFinal(a,12,a.length-12),StandardCharsets.UTF_8);
    }
    private static JSONObject post(Config c,String role,String path,JSONObject body)throws Exception{
        byte[] data=body.toString().getBytes(StandardCharsets.UTF_8);if(data.length>LIMIT)throw new IOException("Pacote excede limite da ponte.");
        HttpsURLConnection conn=(HttpsURLConnection)new URL(c.url+path).openConnection();
        try{
            conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(7000);conn.setReadTimeout(7000);
            conn.setRequestMethod("POST");conn.setDoOutput(true);conn.setRequestProperty("Content-Type","application/json");
            conn.setRequestProperty("Authorization","Bearer "+hex(derive(c,role)));
            conn.setFixedLengthStreamingMode(data.length);
            try(OutputStream o=conn.getOutputStream()){o.write(data);}
            int code=conn.getResponseCode();if(code!=200)throw new IOException("Ponte HTTP "+code);
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            try(InputStream in=conn.getInputStream()){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){if(out.size()+n>LIMIT)throw new IOException("Resposta grande demais");out.write(b,0,n);}}
            return new JSONObject(out.toString("UTF-8"));
        }finally{conn.disconnect();}
    }
    public static String exchange(String line,int timeout)throws Exception{
        Config c=current();String id=UUID.randomUUID().toString().replace("-","");
        post(c,"caixa","/submit",new JSONObject().put("id",id).put("box",seal(c,id,"request",line)));
        long end=android.os.SystemClock.elapsedRealtime()+Math.max(30000,timeout);
        while(android.os.SystemClock.elapsedRealtime()<end){
            JSONObject result=post(c,"caixa","/result",new JSONObject().put("id",id));
            if("done".equals(result.optString("state")))return open(c,id,"response",result.getString("box"));
            Thread.sleep(700);
        }
        throw new IOException("Master remoto não respondeu. Fila local preservada.");
    }
    public static void masterCycle(int port)throws Exception{
        if(!enabled())return;
        Config c=current();JSONObject job=post(c,"master","/take",new JSONObject());
        if(!"job".equals(job.optString("state")))return;
        String id=job.getString("id");if(!id.matches("[0-9a-f]{32}"))throw new IOException("ID inválido");
        String line=open(c,id,"request",job.getString("box"));
        if(line.contains("\n")||line.contains("\r")||line.length()>LIMIT)throw new IOException("Comando inválido");
        if(!line.startsWith("TECHCELL_LABINT_"))throw new IOException("Protocolo inválido");
        String answer;
        try(Socket socket=new Socket()){
            socket.connect(new InetSocketAddress("127.0.0.1",port),2000);socket.setSoTimeout(30000);
            BufferedWriter w=new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(),StandardCharsets.UTF_8));
            BufferedReader r=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.UTF_8));
            w.write(line);w.newLine();w.flush();answer=r.readLine();
        }
        if(answer==null)throw new IOException("Master local não respondeu.");
        post(c,"master","/finish",new JSONObject().put("id",id).put("box",seal(c,id,"response",answer)));
    }
}
