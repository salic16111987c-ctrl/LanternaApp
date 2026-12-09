package com.techcell.caixadaloja;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.*;
import android.view.ViewGroup;

public final class TechCellIntegrationHomeActivity extends Activity {
    private LinearLayout root;
    private TextView status;
    private void button(String label, Class<?> target) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        TechCellUi.styleSecondary(this,b);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,TechCellUi.dp(this,56));
        p.setMargins(0,TechCellUi.dp(this,8),0,0);
        root.addView(b,p);
        b.setOnClickListener(v->startActivity(new Intent(this,target)));
    }
    private TextView label(String s,int size) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(size);
        t.setTextColor(TechCellUi.TEXT); return t;
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state); TechCellUi.applyWindowChrome(this);
        ScrollView scroll=new ScrollView(this); scroll.setBackgroundColor(TechCellUi.BG);
        root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        int p=TechCellUi.dp(this,18); root.setPadding(p,p,p,p); scroll.addView(root);
        root.addView(label("TECH CELL ACS — R72",27));
        TextView warning=label("INTEGRAÇÃO EXPERIMENTAL • NÃO COMERCIAL",16);
        warning.setTextColor(TechCellUi.ORANGE); root.addView(warning);
        root.addView(label("Banco separado, Firebase bloqueado. Use somente produtos, vendas e valores fictícios. Não importe backups reais. O Caixa comercial e a R69 permanecem instalados separadamente.",14));
        status=label("",14); root.addView(status);
        button("1. Configurar Master / Caixa experimental",ConfiguracaoDispositivoActivity.class);
        button("2. Gestão e PDV — simulação local",GestaoActivity.class);
        button("3. Caixa — lançamentos fictícios",MainActivity.class);
        button("4. Laboratório R08 integrado — diagnóstico de conexão",TechCellLabIntegrationActivity.class);
        Button vpn=new Button(this); vpn.setAllCaps(false); vpn.setText("5. Comunicação remota — VPN Tailscale");
        TechCellUi.styleSecondary(this,vpn); root.addView(vpn,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,TechCellUi.dp(this,56)));
        vpn.setOnClickListener(v->configurarVpn());
        root.addView(label("Teste comercial isolado: TCP 28765 e descoberta 28766. Diagnóstico LAB: TCP 18765, somente dados fictícios. Não execute outro servidor LAB simultaneamente no mesmo aparelho. Não exponha as portas à internet.",12));
        setContentView(scroll);
    }
    private void configurarVpn(){
        GestaoDbHelper.SyncContext c;
        GestaoDbHelper db=new GestaoDbHelper(this);
        try{c=db.getSyncContext();}finally{db.close();}
        if(!c.configurado){
            Toast.makeText(this,"Configure e pareie os aparelhos na rede local primeiro.",Toast.LENGTH_LONG).show();return;
        }
        if("MASTER".equalsIgnoreCase(c.papelDispositivo)){
            new android.app.AlertDialog.Builder(this).setTitle("Master — VPN")
                .setMessage("Conecte o Tailscale neste aparelho e no Caixa à mesma rede privada. No Caixa, informe o IP Tailscale deste Master. Não abra portas no roteador. O serviço existente permanece ativo.")
                .setPositiveButton("OK",null).show();return;
        }
        if(c.masterAuthToken==null||c.masterAuthToken.trim().isEmpty()){
            Toast.makeText(this,"Pareie o Caixa na rede local primeiro.",Toast.LENGTH_LONG).show();return;
        }
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
        int p=TechCellUi.dp(this,20);box.setPadding(p,p,p,0);
        TextView msg=label("IP privado do Master no Tailscale. O endereço LAN original e o pareamento são preservados. Em modo remoto, se a VPN cair, as vendas ficam na fila. Para voltar à LAN, escolha REDE LOCAL.",14);
        box.addView(msg);
        EditText ip=new EditText(this);ip.setSingleLine(true);ip.setHint("100.x.x.x");
        ip.setText(TechCellVpnTransport.address());box.addView(ip);
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this)
            .setTitle("Comunicação remota R72").setView(box)
            .setPositiveButton("ATIVAR VPN",null)
            .setNeutralButton("REDE LOCAL",(d,w)->{
                TechCellVpnTransport.configure(TechCellVpnTransport.address(),false);
                refreshStatus();Toast.makeText(this,"Modo local restaurado.",Toast.LENGTH_SHORT).show();
            }).setNegativeButton("Cancelar",null).create();
        dialog.setOnShowListener(x->dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String addr=ip.getText().toString().trim();
            if(!TechCellVpnTransport.validAddress(addr)){ip.setError("IP Tailscale inválido");return;}
            dialog.dismiss();
            new Thread(()->{
                String result;
                try{
                    TechCellVpnTransport.beginProbe(addr);
                    TechCellLanClient.MasterInfo info=TechCellLanClient.testarConexao(c.masterHost,c.masterPort,c.dispositivoUuid);
                    if(!c.masterDeviceUuid.equals(info.dispositivoUuid)||!c.empresaUuid.equals(info.empresaUuid)||!c.filialUuid.equals(info.filialUuid)){
                        throw new IllegalStateException("Master diferente do pareamento original. Configuração anterior preservada.");
                    }
                    TechCellVpnTransport.configure(addr,true);
                    result="Master encontrado pela VPN. Confira a sincronização automática.";
                }catch(Exception e){result="Teste VPN: "+e.getMessage();}finally{TechCellVpnTransport.endProbe();}
                final String message=result;
                runOnUiThread(()->{if(!isFinishing()){refreshStatus();new android.app.AlertDialog.Builder(this)
                    .setTitle("Diagnóstico remoto").setMessage(message).setPositiveButton("OK",null).show();}});
            },"R72-VPN-test").start();
        }));
        dialog.show();
    }
    private void refreshStatus(){
        GestaoDbHelper db=new GestaoDbHelper(this);
        try{
            GestaoDbHelper.SyncContext c=db.getSyncContext();
            status.setText("Perfil de teste: "+(c.configurado?c.papelDispositivo:"não configurado")+
                "\nTransporte: "+(TechCellVpnTransport.active()?"VPN "+TechCellVpnTransport.address():"rede local")+
                "\n"+TechCellSyncCoordinator.resumo(this));
        }finally{db.close();}
    }
    @Override public void onResume(){
        super.onResume();
        refreshStatus();
        TechCellBackgroundSync.garantir(this);
    }
}