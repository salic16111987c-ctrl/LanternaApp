package com.techcell.caixadaloja;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;

/** R72: explicit test-only VPN route; original LAN route stays unchanged. */
public final class TechCellVpnTransport {
    private static volatile Context app;
    private static final ThreadLocal<String> PROBE=new ThreadLocal<>();
    public static void beginProbe(String addr){PROBE.set(addr);}
    public static void endProbe(){PROBE.remove();}
    private static final String PREF="techcell_r72_vpn";
    private TechCellVpnTransport(){}
    public static void init(Context c){app=c.getApplicationContext();}
    private static SharedPreferences prefs(){
        if(app==null)throw new IllegalStateException("Transporte não inicializado");
        return app.getSharedPreferences(PREF,Context.MODE_PRIVATE);
    }
    public static boolean active(){return app!=null && prefs().getBoolean("enabled",false);}
    public static String address(){return prefs().getString("address","");}
    public static boolean validAddress(String text){
        if(text==null||!text.matches("100[.]([0-9]{1,3})[.]([0-9]{1,3})[.]([0-9]{1,3})"))return false;
        String[] p=text.split("[.]");
        try {int b=Integer.parseInt(p[1]),c=Integer.parseInt(p[2]),d=Integer.parseInt(p[3]);
            return b>=64&&b<=127&&c<=255&&d<=255;
        } catch(Exception e){return false;}
    }
    public static void configure(String address, boolean enabled){
        if(enabled&&!validAddress(address))throw new IllegalArgumentException("Informe o IP Tailscale 100.64 a 100.127 do Master.");
        if(!prefs().edit().putString("address",address).putBoolean("enabled",enabled).commit())
            throw new IllegalStateException("Não foi possível salvar a configuração.");
    }
    private static Network vpnNetwork(InetAddress target) throws IOException {
        ConnectivityManager cm=(ConnectivityManager)app.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network n=cm==null?null:cm.getActiveNetwork();
        NetworkCapabilities cap=n==null?null:cm.getNetworkCapabilities(n);
        LinkProperties lp=n==null?null:cm.getLinkProperties(n);
        if(cap==null||!cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)||lp==null)
            throw new IOException("VPN indisponível: conecte o Tailscale. Fila preservada.");
        boolean overlay=false, route=false;
        for(LinkAddress a:lp.getLinkAddresses())if(validAddress(a.getAddress().getHostAddress()))overlay=true;
        for(RouteInfo r:lp.getRoutes())if(r.matches(target))route=true;
        if(!overlay||!route)throw new IOException("VPN sem rota Tailscale para o Master. Fila preservada.");
        return n;
    }
    public static void connect(Socket socket,String lanHost,int port,int timeout) throws IOException {
        String probe=PROBE.get();
        if(probe==null&&!active()){
            socket.connect(new InetSocketAddress(lanHost,port),timeout);
            return;
        }
        String remote=probe==null?address():probe;
        if(!validAddress(remote))throw new IOException("IP VPN inválido.");
        InetAddress target=InetAddress.getByName(remote);
        Network n=vpnNetwork(target);
        // Never retry over cellular or another default route when VPN is selected.
        n.bindSocket(socket);
        socket.connect(new InetSocketAddress(target,port),Math.max(timeout,8000));
        if(!n.equals(vpnNetwork(target))) {
            socket.close(); throw new IOException("VPN mudou durante a conexão. Fila preservada.");
        }
    }
}
