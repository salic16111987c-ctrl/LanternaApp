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
        Button relay=new Button(this);relay.setAllCaps(false);relay.setText("5. Ponte própria — comunicação remota");
        TechCellUi.styleSecondary(this,relay);root.addView(relay,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,TechCellUi.dp(this,56)));
        relay.setOnClickListener(v->configurarPonte());
        root.addView(label("Teste comercial isolado: TCP 28765 e descoberta 28766. Diagnóstico LAB: TCP 18765, somente dados fictícios. Não execute outro servidor LAB simultaneamente no mesmo aparelho. Não exponha as portas à internet.",12));
        setContentView(scroll);
    }
    private void configurarPonte(){
        GestaoDbHelper db=new GestaoDbHelper(this);
        GestaoDbHelper.SyncContext c;
        try{c=db.getSyncContext();}finally{db.close();}
        if(!c.configurado){Toast.makeText(this,"Configure Master/Caixa primeiro.",Toast.LENGTH_LONG).show();return;}
        boolean master="MASTER".equalsIgnoreCase(c.papelDispositivo);
        if(!master&&(c.masterAuthToken==null||c.masterAuthToken.trim().isEmpty())){
            Toast.makeText(this,"Pareie pela rede local antes de ativar a ponte.",Toast.LENGTH_LONG).show();return;
        }
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
        int p=TechCellUi.dp(this,16);box.setPadding(p,p,p,0);
        box.addView(label("Somente dados fictícios. A ponte precisa de servidor HTTPS próprio ativo. O modo local é preservado.",13));
        EditText url=new EditText(this);url.setSingleLine(true);url.setHint("https://servidor:8443");url.setText(TechCellOwnRelay.url());box.addView(url);
        EditText secret=new EditText(this);secret.setSingleLine(true);secret.setHint("Chave de teste: 64 caracteres hex");secret.setText(TechCellOwnRelay.secret());
        secret.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(secret);
        if(master){Button gerar=new Button(this);gerar.setText("Gerar nova chave de laboratório");gerar.setOnClickListener(v->secret.setText(TechCellOwnRelay.newSecret()));box.addView(gerar);}
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this)
            .setTitle(master?"Ponte própria — Master":"Ponte própria — Caixa").setView(box)
            .setPositiveButton("ATIVAR",null)
            .setNeutralButton("REDE LOCAL",(d,w)->{TechCellOwnRelay.disable();refreshStatus();})
            .setNegativeButton("Cancelar",null).create();
        dialog.setOnShowListener(x->dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                final TechCellOwnRelay.Config config=TechCellOwnRelay.validate(url.getText().toString().trim(),secret.getText().toString().trim());
                if(master){TechCellOwnRelay.save(config);dialog.dismiss();refreshStatus();return;}
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                new Thread(()->{
                    String result;
                    boolean ok=false;
                    try{
                        TechCellOwnRelay.beginProbe(config);
                        TechCellLanClient.MasterInfo info=TechCellLanClient.testarConexao(c.masterHost,c.masterPort,c.dispositivoUuid);
                        if(!c.masterDeviceUuid.equals(info.dispositivoUuid)||!c.empresaUuid.equals(info.empresaUuid)||!c.filialUuid.equals(info.filialUuid))
                            throw new IllegalStateException("Master diferente do pareamento original.");
                        TechCellOwnRelay.save(config);ok=true;
                        result="Master confirmado pela ponte. A sincronização usará o novo canal.";
                    }catch(Exception e){result="Ponte indisponível. Configuração anterior preservada: "+e.getMessage();}
                    finally{TechCellOwnRelay.endProbe();}
                    final boolean confirmed=ok;final String msg=result;
                    runOnUiThread(()->{if(!isFinishing()){
                        if(confirmed){dialog.dismiss();refreshStatus();}
                        else if(dialog.isShowing())dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                        new android.app.AlertDialog.Builder(this).setTitle("Diagnóstico remoto").setMessage(msg).setPositiveButton("OK",null).show();
                    }});
                },"R72-Relay-Confirm").start();
            }catch(Exception e){Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show();}
        }));
        dialog.show();
    }
    private void refreshStatus(){
        GestaoDbHelper db=new GestaoDbHelper(this);
        try{
            GestaoDbHelper.SyncContext c=db.getSyncContext();
            status.setText("Perfil de teste: "+(c.configurado?c.papelDispositivo:"não configurado")+
                "\nTransporte: "+(TechCellOwnRelay.enabled()?"ponte própria configurada":"rede local")+
                "\n"+TechCellSyncCoordinator.resumo(this));
        }finally{db.close();}
    }
    @Override public void onResume(){
        super.onResume();
        refreshStatus();
        TechCellBackgroundSync.garantir(this);
    }
}