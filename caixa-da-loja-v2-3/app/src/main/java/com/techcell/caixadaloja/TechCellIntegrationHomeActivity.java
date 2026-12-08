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
        root.addView(label("TECH CELL ACS — R71",27));
        TextView warning=label("INTEGRAÇÃO EXPERIMENTAL • NÃO COMERCIAL",16);
        warning.setTextColor(TechCellUi.ORANGE); root.addView(warning);
        root.addView(label("Banco separado, Firebase bloqueado. Use somente produtos, vendas e valores fictícios. Não importe backups reais. O Caixa comercial e a R69 permanecem instalados separadamente.",14));
        status=label("",14); root.addView(status);
        button("1. Configurar Master / Caixa experimental",ConfiguracaoDispositivoActivity.class);
        button("2. Gestão e PDV — simulação local",GestaoActivity.class);
        button("3. Caixa — lançamentos fictícios",MainActivity.class);
        button("4. Laboratório R08 integrado — diagnóstico de conexão",TechCellLabIntegrationActivity.class);
        root.addView(label("Teste comercial isolado: TCP 28765 e descoberta 28766. Diagnóstico LAB: TCP 18765, somente dados fictícios. Não execute outro servidor LAB simultaneamente no mesmo aparelho. Não exponha as portas à internet.",12));
        setContentView(scroll);
    }
    @Override public void onResume(){
        super.onResume();
        GestaoDbHelper db=new GestaoDbHelper(this);
        try {
            GestaoDbHelper.SyncContext c=db.getSyncContext();
            status.setText("Perfil de teste: "+(c.configurado?c.papelDispositivo:"não configurado")+
                "\n"+TechCellSyncCoordinator.resumo(this));
        } finally {db.close();}
        TechCellBackgroundSync.garantir(this);
    }
}