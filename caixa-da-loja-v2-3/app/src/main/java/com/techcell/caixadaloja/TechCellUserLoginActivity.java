package com.techcell.caixadaloja;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.firebase.auth.FirebaseUser;

public class TechCellUserLoginActivity extends Activity {
    private static final int REQ_DEV=702;
    private static final int REQ_RECUPERAR=703;
    private boolean ocupado;
    private long tentativaLogin;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView statusLogin;

    private int dp(int v){ return TechCellUi.dp(this,v); }
    private TextView txt(String s,int size,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(TechCellUi.TEXT);
        if(bold)t.setTypeface(null,android.graphics.Typeface.BOLD);return t;
    }
    private Button botao(String s){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setTextSize(14);return b;}

    @Override protected void onCreate(Bundle b){
        super.onCreate(b);TechCellUi.applyWindowChrome(this);render();
        FirebaseUser atual=null;
        try{atual=TechCellCloudSync.auth(this).getCurrentUser();}catch(Throwable ignored){}
        if(atual!=null && !TechCellAccess.temSessaoValida(this) && !TechCellDeveloperAccess.ehDesenvolvedor(this)) validarContaAtual();
    }

    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode==REQ_DEV && resultCode==RESULT_OK){setResult(RESULT_OK);finish();}
        if(requestCode==REQ_RECUPERAR && resultCode==RESULT_OK){setResult(RESULT_OK);finish();}
    }

    private void render(){
        ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(TechCellUi.BG);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18),dp(30),dp(18),dp(30));scroll.addView(root);

        TextView brand=txt("TECH CELL ACS",27,true);brand.setGravity(Gravity.CENTER);root.addView(brand);
        TextView titulo=txt("Entrar no sistema",23,true);titulo.setGravity(Gravity.CENTER);titulo.setPadding(0,dp(18),0,dp(3));root.addView(titulo);
        TextView sub=txt("Acesso da loja • Master, Gerente ou Caixa",13,false);sub.setTextColor(TechCellUi.MUTED);sub.setGravity(Gravity.CENTER);root.addView(sub);

        LinearLayout info=TechCellUi.card(this);info.setLayoutParams(TechCellUi.fullCardParams(this,18));
        TextView it=txt("FUNCIONA OFFLINE DEPOIS DO PRIMEIRO LOGIN",12,true);it.setTextColor(TechCellUi.GREEN);info.addView(it);
        TextView iv=txt("A conta é validada na nuvem e o nível de acesso fica guardado neste aparelho para a operação continuar se a internet cair.",11,false);iv.setTextColor(TechCellUi.MUTED);iv.setPadding(0,dp(4),0,0);info.addView(iv);root.addView(info);

        LinearLayout card=TechCellUi.card(this);card.setLayoutParams(TechCellUi.fullCardParams(this,10));
        EditText email=new EditText(this);email.setHint("E-mail");email.setSingleLine(true);email.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);card.addView(email);
        EditText senha=new EditText(this);senha.setHint("Senha");senha.setSingleLine(true);senha.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);card.addView(senha);
        Button entrar=botao("Entrar");TechCellUi.stylePrimary(this,entrar,TechCellUi.BLUE);
        entrar.setOnClickListener(v->entrar(email.getText().toString().trim(),senha.getText().toString(),entrar));
        LinearLayout.LayoutParams ep=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(52));ep.setMargins(0,dp(12),0,0);card.addView(entrar,ep);

        statusLogin=txt("Aguardando login.",12,true);statusLogin.setTextColor(TechCellUi.MUTED);statusLogin.setPadding(0,dp(10),0,0);card.addView(statusLogin);root.addView(card);

        // Recuperacao oficial da R57 para aparelho cujo vinculo se perdeu.
        // Nenhum banco e apagado: exige login Firebase e autorizacao do Master.
        LinearLayout recuperacao=TechCellUi.card(this);
        recuperacao.setLayoutParams(TechCellUi.fullCardParams(this,10));
        recuperacao.addView(txt("Atenção: acesso para Caixa remoto",13,true));
        TextView aviso=txt("Se este celular era o Master, entre com seu e-mail e senha no campo acima. Não use a recuperação de Caixa remoto e não crie outra empresa.",11,false);
        aviso.setTextColor(TechCellUi.MUTED);
        recuperacao.addView(aviso);
        Button recuperar=botao("Recuperar acesso pelo Firebase");
        TechCellUi.styleSecondary(this,recuperar);
        recuperar.setOnClickListener(v->startActivityForResult(
                new Intent(this,TechCellCloudFirstLoginActivity.class),REQ_RECUPERAR));
        recuperacao.addView(recuperar,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(48)));
        root.addView(recuperacao);

        LinearLayout dev=TechCellUi.card(this);dev.setLayoutParams(TechCellUi.fullCardParams(this,10));
        TextView dt=txt("Você é o Desenvolvedor da plataforma?",13,true);dev.addView(dt);
        TextView dd=txt("Use um acesso separado das contas Master das lojas.",11,false);dd.setTextColor(TechCellUi.MUTED);dd.setPadding(0,dp(3),0,dp(7));dev.addView(dd);
        Button entrarDev=botao("🛠  Acesso do Desenvolvedor");TechCellUi.styleSecondary(this,entrarDev);entrarDev.setOnClickListener(v->startActivityForResult(new Intent(this,TechCellDeveloperLoginActivity.class),REQ_DEV));
        dev.addView(entrarDev,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(48)));root.addView(dev);

        TechCellAccess.Sessao s=TechCellAccess.sessao(this);
        if(s.valida){
            LinearLayout atual=TechCellUi.card(this);atual.setLayoutParams(TechCellUi.fullCardParams(this,8));
            atual.addView(txt("Conta atual",13,true));
            atual.addView(txt(s.nome+"\n"+s.email+" • "+TechCellAccess.perfilExibicao(s.perfil),12,false));
            Button continuar=botao("Continuar com esta conta");TechCellUi.stylePrimary(this,continuar,TechCellUi.GREEN);continuar.setOnClickListener(v->{setResult(RESULT_OK);finish();});
            LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(48));cp.setMargins(0,dp(8),0,0);atual.addView(continuar,cp);root.addView(atual);
        }

        setContentView(scroll);
    }

    private String problemaPreparacao(){
        GestaoDbHelper db=new GestaoDbHelper(getApplicationContext());
        try{
            GestaoDbHelper.SyncContext ctx=db.getSyncContext();
            if(!ctx.configurado){
                return "Este aparelho ainda não foi configurado. Use Entrar pela internet para um Caixa remoto, ou configure o aparelho Master.";
            }
            if(!"MASTER".equalsIgnoreCase(ctx.papelDispositivo)){
                String masterId=ctx.masterDeviceUuid==null?"":ctx.masterDeviceUuid.trim();
                boolean nuvem="NUVEM".equalsIgnoreCase(ctx.masterTipo);
                if(masterId.isEmpty()&&!nuvem){
                    return "Este aparelho ainda não está vinculado ao Master. Faça o pareamento local ou use o acesso remoto pela nuvem.";
                }
            }
            return "";
        }finally{db.close();}
    }

    private void validarContaAtual(){
        if(ocupado)return;ocupado=true;
        if(statusLogin!=null){statusLogin.setText("Validando conta conectada…");statusLogin.setTextColor(TechCellUi.BLUE);}
        Toast.makeText(this,"Validando conta conectada…",Toast.LENGTH_SHORT).show();
        new Thread(()->{
            try{
                TechCellAccess.Sessao s=TechCellAccess.atualizarDaNuvem(getApplicationContext());
                runOnUiThread(()->{
                    ocupado=false;
                    if(statusLogin!=null){statusLogin.setText("Acesso liberado • "+TechCellAccess.perfilExibicao(s.perfil));statusLogin.setTextColor(TechCellUi.GREEN);}
                    Toast.makeText(this,"Acesso: "+TechCellAccess.perfilExibicao(s.perfil),Toast.LENGTH_SHORT).show();setResult(RESULT_OK);finish();
                });
            }catch(Throwable e){
                runOnUiThread(()->{
                    ocupado=false;
                    String m=TechCellCloudUsers.mensagem(e);
                    if(statusLogin!=null){statusLogin.setText("Falha: "+m);statusLogin.setTextColor(TechCellUi.RED);}
                    mostrarErro("Não foi possível validar a conta",m);
                });
            }
        },"TechCell-Access-Validate").start();
    }

    private void entrar(String email,String senha,Button entrar){
        if(ocupado)return;
        if(email.isEmpty()||senha.isEmpty()){Toast.makeText(this,"Informe e-mail e senha.",Toast.LENGTH_LONG).show();return;}

        // R64: primeiro autenticar e verificar no servidor Firebase.
        // A ausencia de configuracao local nao significa ausencia de empresa.
        // A recuperacao segura do Master acontece APOS confirmar a conta.

        final long tentativa=++tentativaLogin;
        ocupado=true;entrar.setEnabled(false);entrar.setText("Entrando…");
        if(statusLogin!=null){statusLogin.setText("1/2 • Conferindo e-mail e senha…");statusLogin.setTextColor(TechCellUi.BLUE);}
        TechCellAccess.encerrar(this);

        handler.postDelayed(()->{
            if(!ocupado || tentativa!=tentativaLogin)return;
            tentativaLogin++;ocupado=false;
            try{TechCellCloudSync.auth(this).signOut();}catch(Throwable ignored){}
            entrar.setEnabled(true);entrar.setText("Entrar");
            if(statusLogin!=null){statusLogin.setText("Tempo esgotado. Verifique a internet e tente novamente.");statusLogin.setTextColor(TechCellUi.RED);}
            mostrarErro("Sem resposta da nuvem","O login demorou mais de 25 segundos. Verifique a internet deste aparelho e tente novamente.");
        },25000L);

        TechCellCloudSync.auth(this).signInWithEmailAndPassword(email,senha).addOnCompleteListener(this,t->{
            if(tentativa!=tentativaLogin)return;
            if(!t.isSuccessful()){
                tentativaLogin++;ocupado=false;entrar.setEnabled(true);entrar.setText("Entrar");
                String m=TechCellCloudUsers.mensagem(t.getException());
                if(statusLogin!=null){statusLogin.setText("Falha no e-mail/senha: "+m);statusLogin.setTextColor(TechCellUi.RED);}
                mostrarErro("Não foi possível entrar",m);return;
            }
            if(statusLogin!=null){statusLogin.setText("2/2 • Login confirmado. Validando empresa e nível de acesso…");statusLogin.setTextColor(TechCellUi.BLUE);}
            new Thread(()->{
                try{
                    TechCellAccess.Sessao s=TechCellAccess.atualizarDaNuvem(getApplicationContext());
                    runOnUiThread(()->{
                        if(tentativa!=tentativaLogin)return;
                        tentativaLogin++;ocupado=false;
                        if(statusLogin!=null){statusLogin.setText("Acesso liberado • "+TechCellAccess.perfilExibicao(s.perfil));statusLogin.setTextColor(TechCellUi.GREEN);}
                        Toast.makeText(this,"Bem-vindo • "+TechCellAccess.perfilExibicao(s.perfil),Toast.LENGTH_SHORT).show();setResult(RESULT_OK);finish();
                    });
                }catch(Throwable e){
                    boolean precisaRecuperar = e instanceof TechCellMasterRecovery.MasterDiferenteException;
                    // R66: manter a autenticacao de proprietario somente para
                    // inspecao e recuperacao EXPLICITA do dispositivo Master.
                    if(!precisaRecuperar) TechCellAccess.encerrar(getApplicationContext());
                    runOnUiThread(()->{
                        if(tentativa!=tentativaLogin)return;
                        tentativaLogin++;ocupado=false;entrar.setEnabled(true);entrar.setText("Entrar");
                        if(precisaRecuperar){
                            mostrarRecuperacaoMasterConfirmada();
                            return;
                        }
                        String m=TechCellCloudUsers.mensagem(e);
                        if(statusLogin!=null){statusLogin.setText("Acesso não autorizado: "+m);statusLogin.setTextColor(TechCellUi.RED);}
                        mostrarErro("Acesso não autorizado",m);
                    });
                }
            },"TechCell-Access-Login").start();
        });
    }

    private void mostrarRecuperacaoMasterConfirmada(){
        if(statusLogin!=null){
            statusLogin.setText("Conta proprietária reconhecida. Conferindo Master na nuvem…");
            statusLogin.setTextColor(TechCellUi.BLUE);
        }
        new Thread(()->{
            try{
                TechCellMasterRecovery.Diagnostico d =
                        TechCellMasterRecovery.consultar(getApplicationContext());
                runOnUiThread(()->{
                    if(isFinishing())return;
                    String master = d.masterAntigoId;
                    String mostrado = master.length()>8 ? master.substring(0,8)+"…" : master;
                    new AlertDialog.Builder(this)
                        .setTitle("Recuperar Master já cadastrado")
                        .setMessage("O Firebase reconheceu esta conta como proprietária e encontrou UM Master existente.\\n\\n" +
                            "Identificação do Master: "+mostrado+"\\n" +
                            "Registros comerciais no banco local: "+d.registrosLocais+"\\n\\n" +
                            "Confirme somente se este celular era realmente o Master original " +
                            "e não existe outro Master operando ao mesmo tempo.\\n\\n" +
                            "O aplicativo fará um backup do banco antes de recuperar o vínculo. " +
                            "Não será criada outra empresa nem alterado o Firebase.")
                        .setPositiveButton("Confirmar recuperação",(dialog,which)->executarRecuperacaoMaster(d))
                        .setNegativeButton("Cancelar",null)
                        .setCancelable(false).show();
                });
            }catch(Throwable erro){
                runOnUiThread(()->{
                    if(statusLogin!=null){
                        statusLogin.setText("Recuperação bloqueada para proteger os dados.");
                        statusLogin.setTextColor(TechCellUi.RED);
                    }
                    mostrarErro("Master não recuperado",TechCellCloudUsers.mensagem(erro));
                });
            }
        },"TechCell-R66-ConsultarMaster").start();
    }

    private void executarRecuperacaoMaster(TechCellMasterRecovery.Diagnostico d){
        if(ocupado)return;
        ocupado=true;
        if(statusLogin!=null){
            statusLogin.setText("Fazendo backup e restaurando identificação do Master…");
            statusLogin.setTextColor(TechCellUi.BLUE);
        }
        new Thread(()->{
            try{
                String backup=TechCellMasterRecovery.confirmar(getApplicationContext(),d);
                TechCellAccess.Sessao sessao=TechCellAccess.atualizarDaNuvem(getApplicationContext());
                TechCellBackgroundSync.garantir(getApplicationContext());
                runOnUiThread(()->{
                    ocupado=false;
                    if(isFinishing())return;
                    Toast.makeText(this,"Master identificado: "+TechCellAccess.perfilExibicao(sessao.perfil),Toast.LENGTH_LONG).show();
                    new AlertDialog.Builder(this)
                        .setTitle("Identificação do Master recuperada")
                        .setMessage("A empresa existente foi vinculada sem importar nem apagar dados.\\n\\n" +
                            "O backup local anterior foi preservado no aplicativo.\\n\\n" +
                            "Confira os produtos, vendas e dados da nuvem antes de operar comercialmente.")
                        .setPositiveButton("Continuar",(dialog,which)->{
                            setResult(RESULT_OK);
                            finish();
                        }).setCancelable(false).show();
                });
            }catch(Throwable erro){
                runOnUiThread(()->{
                    ocupado=false;
                    if(statusLogin!=null){
                        statusLogin.setText("Recuperação incompleta. Verifique a mensagem.");
                        statusLogin.setTextColor(TechCellUi.RED);
                    }
                    mostrarErro("Falha na recuperação do Master",TechCellCloudUsers.mensagem(erro));
                });
            }
        },"TechCell-R66-ConfirmarMaster").start();
    }

    @Override public void onBackPressed(){
        if(TechCellAccess.controleAtivo(this) && !TechCellAccess.temSessaoValida(this) && !TechCellDeveloperAccess.ehDesenvolvedor(this)){
            new AlertDialog.Builder(this).setTitle("Login necessário")
                    .setMessage("Entre com uma conta da loja ou use o Acesso do Desenvolvedor.")
                    .setPositiveButton("OK",null).show();return;
        }
        super.onBackPressed();
    }

    private void mostrarErro(String titulo,String msg){new AlertDialog.Builder(this).setTitle(titulo).setMessage(msg==null?"Erro desconhecido":msg).setPositiveButton("OK",null).show();}
}
