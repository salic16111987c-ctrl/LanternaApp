package com.techcell.caixadaloja;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;
import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public class TechCellHomeActivity extends Activity {
    private boolean abrindoLogin;
    private boolean checandoAprovacoes;
    private boolean avisoAprovacoesAberto;
    private boolean checandoDeveloper;
    private static final int REQ_LOGIN=701;
    private static final int REQ_DEVELOPER=702;
    private static final int REQ_EXPORTAR_BACKUP=709;
    private static final int REQ_EXPORTAR_RES_GATE=710;
    private boolean auditoriaRodando;
    private int dp(int v){return TechCellUi.dp(this,v);}
    private TextView text(String v,int s,boolean b){TextView t=new TextView(this);t.setText(v);t.setTextSize(s);t.setTextColor(TechCellUi.TEXT);if(b)t.setTypeface(null,android.graphics.Typeface.BOLD);return t;}
    private LinearLayout modulo(String icon,String titulo,String detalhe,boolean destaque){
        LinearLayout card=TechCellUi.card(this);card.setLayoutParams(TechCellUi.fullCardParams(this,12));
        LinearLayout top=new LinearLayout(this);top.setOrientation(LinearLayout.HORIZONTAL);top.setGravity(Gravity.CENTER_VERTICAL);
        TextView ic=text(icon,27,false);top.addView(ic,new LinearLayout.LayoutParams(dp(46),ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout texts=new LinearLayout(this);texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(titulo,19,true));TextView sub=text(detalhe,12,false);sub.setTextColor(TechCellUi.MUTED);sub.setPadding(0,dp(3),0,0);texts.addView(sub);
        top.addView(texts,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));card.addView(top);
        Button abrir=new Button(this);abrir.setText("Abrir  →");abrir.setTextSize(14);if(destaque)TechCellUi.stylePrimary(this,abrir);else TechCellUi.styleSecondary(this,abrir);
        LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(48));bp.setMargins(0,dp(12),0,0);card.addView(abrir,bp);card.setTag(abrir);return card;
    }

    @Override protected void onCreate(Bundle savedInstanceState){
        super.onCreate(savedInstanceState);TechCellUi.applyWindowChrome(this);TechCellBackgroundSync.garantir(this);abrirOuRenderizar();
    }
    @Override protected void onResume(){super.onResume();TechCellBackgroundSync.garantir(this);abrirOuRenderizar();}
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode==REQ_LOGIN||requestCode==REQ_DEVELOPER){abrindoLogin=false;abrirOuRenderizar();}
        if(requestCode==REQ_EXPORTAR_BACKUP && resultCode==RESULT_OK && data!=null && data.getData()!=null){
            exportarBackupEscolhido(data.getData());
        }
        if(requestCode==REQ_EXPORTAR_RES_GATE && resultCode==RESULT_OK && data!=null && data.getData()!=null){
            exportarBancoRecuperado(data.getData());
        }
    }

    private boolean modoTeste(){
        return TechCellDeveloperTestMode.ativo(this)
                && TechCellCloudSync.estaAutenticado(this)
                && TechCellDeveloperAccess.ehDesenvolvedor(this);
    }

    private boolean modoDeveloper(){
        return !TechCellDeveloperTestMode.ativo(this)
                && TechCellCloudSync.estaAutenticado(this)
                && TechCellDeveloperAccess.ehDesenvolvedor(this);
    }

    private void abrirOuRenderizar(){
        if(modoTeste()){
            abrindoLogin=false;TechCellBackgroundSync.parar(this);render();return;
        }
        if(modoDeveloper()){
            abrindoLogin=false;TechCellBackgroundSync.parar(this);render();return;
        }
        if(TechCellAccess.controleAtivo(this)&&!TechCellAccess.temSessaoValida(this)){
            if(!abrindoLogin){abrindoLogin=true;startActivityForResult(new Intent(this,TechCellUserLoginActivity.class),REQ_LOGIN);}return;
        }
        abrindoLogin=false;render();
        verificarDesenvolvedor();
        if(TechCellAccess.controleAtivo(this)&&TechCellAccess.podeAdministrar(this))verificarAprovacoes();
    }

    private void solicitarExportacaoCopiaFirestore(){
        if(!TechCellMasterRecovery.emSeguranca(this) ||
           !TechCellAccess.temSessaoValida(this)){
            new AlertDialog.Builder(this).setTitle("Acesso nao autorizado")
                .setMessage("Uma sessao Master valida e necessaria para exportar.")
                .setPositiveButton("OK",null).show();return;
        }
        if(TechCellFirebaseRecovery.rodando()){
            new AlertDialog.Builder(this).setTitle("Copia em andamento")
                .setMessage("Pause a copia antes de exportar o arquivo.")
                .setPositiveButton("OK",null).show();return;
        }
        File origem=getDatabasePath(TechCellFirebaseRecovery.DB_NAME);
        if(!origem.isFile() || origem.length()<100){
            new AlertDialog.Builder(this).setTitle("Copia ainda nao iniciada")
                .setMessage("Inicie a recuperacao antes de salvar uma copia.")
                .setPositiveButton("OK",null).show();return;
        }
        new AlertDialog.Builder(this)
            .setTitle("Arquivo comercial confidencial")
            .setMessage("Este arquivo contem dados comerciais e possivelmente dados pessoais. " +
                "Salve somente em local privado e protegido, nunca em grupo publico.")
            .setNegativeButton("Cancelar",null)
            .setPositiveButton("Escolher destino",(d,w)->{
                Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("application/octet-stream");
                intent.putExtra(Intent.EXTRA_TITLE,"TECHCELL_RES_GATE_FIREBASE_R68.db");
                startActivityForResult(intent,REQ_EXPORTAR_RES_GATE);
            }).show();
    }

    private void exportarBancoRecuperado(Uri uri){
        if(TechCellFirebaseRecovery.rodando()){
            new AlertDialog.Builder(this).setTitle("Copia em andamento")
                .setMessage("Pause a recuperacao antes de exportar.")
                .setPositiveButton("OK",null).show();return;
        }
        File origem=getDatabasePath(TechCellFirebaseRecovery.DB_NAME);
        if(!origem.isFile())return;
        new Thread(()->{
            String erro=null;
            try(FileInputStream in=new FileInputStream(origem);
                OutputStream out=getContentResolver().openOutputStream(uri,"w")){
                if(out==null)throw new IllegalStateException("Nao foi possivel criar o arquivo.");
                byte[] b=new byte[65536];int n;
                while((n=in.read(b))!=-1)out.write(b,0,n);
                out.flush();
            }catch(Throwable e){erro=e.getMessage();}
            final String finalErro=erro;
            runOnUiThread(()->{
                if(isFinishing())return;
                new AlertDialog.Builder(this)
                    .setTitle(finalErro==null?"Arquivo salvo":"Falha ao salvar")
                    .setMessage(finalErro==null?
                        "O banco separado do Firebase foi exportado. Guarde em local seguro. " +
                        "O sistema comercial continua bloqueado.":finalErro)
                    .setPositiveButton("OK",null).show();
            });
        },"TechCell-R68-ExportarFirebase").start();
    }

    private void solicitarExportacaoBackup(){
        if(!TechCellMasterRecovery.emSeguranca(this) ||
           !TechCellAccess.temSessaoValida(this)) {
            new AlertDialog.Builder(this).setTitle("Acesso nao autorizado")
                .setMessage("Entre com a conta Master antes de exportar o banco.")
                .setPositiveButton("OK",null).show();
            return;
        }
        String origem = getSharedPreferences("techcell_master_recovery_r66",MODE_PRIVATE)
                .getString("backup","");
        if(origem.isEmpty() || !new File(origem).isFile()){
            new AlertDialog.Builder(this).setTitle("Backup nao encontrado")
                .setMessage("O arquivo interno da recuperacao nao esta disponivel.")
                .setPositiveButton("OK",null).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/octet-stream");
        intent.putExtra(Intent.EXTRA_TITLE,
                "TECHCELL_MASTER_BACKUP_ANTES_DA_RECUPERACAO.db");
        startActivityForResult(intent,REQ_EXPORTAR_BACKUP);
    }

    private void exportarBackupEscolhido(Uri destino){
        String origem = getSharedPreferences("techcell_master_recovery_r66",MODE_PRIVATE)
                .getString("backup","");
        File backup = new File(origem);
        if(origem.isEmpty() || !backup.isFile()) {
            new AlertDialog.Builder(this).setTitle("Backup ausente")
                .setMessage("O arquivo original nao foi encontrado. Nenhum dado foi alterado.")
                .setPositiveButton("OK",null).show();
            return;
        }
        new Thread(()->{
            String erro = null;
            try(FileInputStream in=new FileInputStream(backup);
                OutputStream out=getContentResolver().openOutputStream(destino,"w")){
                if(out==null)throw new IllegalStateException("Destino nao gravavel.");
                byte[] buf=new byte[65536];int n;
                while((n=in.read(buf))!=-1)out.write(buf,0,n);
                out.flush();
            }catch(Exception e){erro=e.getMessage();}
            final String erroFinal=erro;
            runOnUiThread(()->{
                if(isFinishing())return;
                new AlertDialog.Builder(this).setTitle(erroFinal==null?
                        "Copia exportada":"Falha ao exportar")
                    .setMessage(erroFinal==null?
                        "A copia de seguranca foi salva no local escolhido. " +
                        "Mantenha o arquivo original guardado. Nenhum dado do caixa foi alterado." :
                        erroFinal)
                    .setPositiveButton("OK",null).show();
            });
        },"TechCell-R67-ExportacaoBackup").start();
    }

    private void verificarDesenvolvedor(){
        if(checandoDeveloper||!TechCellCloudSync.estaAutenticado(this))return;
        checandoDeveloper=true;
        final boolean antes=TechCellDeveloperAccess.ehDesenvolvedor(this);
        new Thread(()->{
            try{
                TechCellDeveloperAccess.Estado e=TechCellDeveloperAccess.atualizar(getApplicationContext());
                runOnUiThread(()->{
                    checandoDeveloper=false;
                    if(!isFinishing()&&antes!=e.desenvolvedor)abrirOuRenderizar();
                });
            }catch(Throwable ignored){runOnUiThread(()->checandoDeveloper=false);}
        },"TechCell-Developer-Check").start();
    }

    private void verificarAprovacoes(){
        if(checandoAprovacoes||avisoAprovacoesAberto||modoTeste())return;checandoAprovacoes=true;
        new Thread(()->{
            try{
                int n=TechCellDeviceAuthorization.contarPendentes(getApplicationContext());
                runOnUiThread(()->{
                    checandoAprovacoes=false;
                    if(n<=0||isFinishing()||avisoAprovacoesAberto)return;
                    avisoAprovacoesAberto=true;
                    new AlertDialog.Builder(this).setTitle("Novo aparelho aguardando autorização")
                            .setMessage(n==1?"Há 1 aparelho pedindo acesso à empresa.":"Há "+n+" aparelhos pedindo acesso à empresa.")
                            .setPositiveButton("VER AGORA",(d,w)->{avisoAprovacoesAberto=false;startActivity(new Intent(this,TechCellDeviceApprovalsActivity.class));})
                            .setNegativeButton("Depois",(d,w)->avisoAprovacoesAberto=false)
                            .setOnCancelListener(d->avisoAprovacoesAberto=false).show();
                });
            }catch(Throwable ignored){runOnUiThread(()->checandoAprovacoes=false);}
        },"TechCell-PendingDevices").start();
    }

    private void render(){
        GestaoDbHelper confDb=new GestaoDbHelper(this);GestaoDbHelper.SyncContext ctx;
        try{ctx=confDb.getSyncContext();}finally{confDb.close();}

        ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(TechCellUi.BG);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(18),dp(28),dp(18),dp(30));scroll.addView(root);
        TextView brand=text("TECH CELL ACS",29,true);brand.setGravity(Gravity.CENTER);root.addView(brand);

        // R66: o Master recuperado entra primeiro em modo protegido.
        // Nenhum modulo comercial fica disponivel antes da conferencia
        // do banco e de uma decisao consciente sobre a sincronizacao.
        if(TechCellMasterRecovery.emSeguranca(this)){
            LinearLayout aviso=TechCellUi.card(this);
            aviso.setLayoutParams(TechCellUi.fullCardParams(this,18));
            TextView titulo=text("Master reconhecido - recuperação protegida",20,true);
            titulo.setTextColor(TechCellUi.ORANGE);aviso.addView(titulo);
            TextView informacao=text(
                    "O vínculo original foi restaurado após autenticação e um backup do banco local foi preservado. " +
                    "Para evitar perda de dados, a sincronização automática e as vendas estão suspensas. " +
                    "Os registros existentes no Firebase não foram apagados nem substituídos. " +
                    "É necessário comparar o banco local com a nuvem antes de liberar a operação.",
                    13,false);
            informacao.setPadding(0,dp(12),0,0);aviso.addView(informacao);

            Button conferir = new Button(this);
            conferir.setAllCaps(false);
            conferir.setText("Conferir dados locais e Firebase (somente leitura)");
            TechCellUi.stylePrimary(this,conferir);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(58));
            bp.setMargins(0, dp(16), 0, 0);
            aviso.addView(conferir,bp);

            Button exportar = new Button(this);
            exportar.setAllCaps(false);
            exportar.setText("Salvar copia do banco anterior no celular");
            TechCellUi.styleSecondary(this,exportar);
            LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(56));
            ep.setMargins(0,dp(8),0,0);
            aviso.addView(exportar,ep);

            TextView relatorio = text("Ainda nao foi feita a comparacao.\n" +
                "A verificacao nao vai alterar nem sincronizar registros.", 12, false);
            relatorio.setTextIsSelectable(true);
            relatorio.setPadding(0,dp(18),0,dp(8));
            aviso.addView(relatorio);
            conferir.setOnClickListener(v->{
                if(auditoriaRodando)return;
                auditoriaRodando=true;
                conferir.setEnabled(false);
                relatorio.setText("Conferindo somente leitura. Nenhuma gravacao sera realizada.");
                new Thread(()->{
                    String resultado;
                    try{
                        resultado=TechCellRecoveryAudit.conferir(getApplicationContext());
                    }catch(Throwable e){
                        resultado="Erro na auditoria: "+(e.getMessage()==null?
                            e.getClass().getSimpleName():e.getMessage());
                    }
                    final String textoFinal=resultado;
                    runOnUiThread(()->{
                        auditoriaRodando=false;
                        if(isFinishing())return;
                        conferir.setEnabled(true);
                        relatorio.setText(textoFinal);
                    });
                },"TechCell-R67-AuditoriaLeitura").start();
            });
            exportar.setOnClickListener(v->solicitarExportacaoBackup());

            TextView avisoR68=text(
                "R68 - Recuperar dados do Firebase para uma CÓPIA LOCAL SEPARADA. " +
                "A cópia não sobrescreve o banco comercial e não envia alterações ao Firebase. " +
                "Deixe esta tela aberta durante a leitura; pode pausar e retomar.", 12, false);
            avisoR68.setPadding(0,dp(20),0,dp(10));
            aviso.addView(avisoR68);

            Button iniciarCopia = new Button(this);
            iniciarCopia.setText("Iniciar / retomar cópia do Firebase");
            iniciarCopia.setAllCaps(false);
            TechCellUi.stylePrimary(this,iniciarCopia);
            aviso.addView(iniciarCopia,new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,dp(62)));

            Button pausarCopia = new Button(this);
            pausarCopia.setText("Pausar após o lote atual");
            pausarCopia.setAllCaps(false);
            TechCellUi.styleSecondary(this,pausarCopia);
            LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,dp(56));
            cp.setMargins(0,dp(8),0,0);
            aviso.addView(pausarCopia,cp);

            Button conferirCopia = new Button(this);
            conferirCopia.setText("Ver andamento da cópia");
            conferirCopia.setAllCaps(false);
            TechCellUi.styleSecondary(this,conferirCopia);
            aviso.addView(conferirCopia,new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,dp(54)));

            Button guardarCopia = new Button(this);
            guardarCopia.setText("Exportar banco recuperado (arquivo privado)");
            guardarCopia.setAllCaps(false);
            TechCellUi.styleSecondary(this,guardarCopia);
            aviso.addView(guardarCopia,new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,dp(54)));

            TextView statusCopia=text(TechCellFirebaseRecovery.resumo(this),12,false);
            statusCopia.setTextIsSelectable(true);
            statusCopia.setPadding(0,dp(12),0,dp(10));
            aviso.addView(statusCopia);

            pausarCopia.setEnabled(TechCellFirebaseRecovery.rodando());
            iniciarCopia.setEnabled(!TechCellFirebaseRecovery.rodando());
            iniciarCopia.setOnClickListener(v->{
                if(TechCellFirebaseRecovery.rodando())return;
                new AlertDialog.Builder(this)
                    .setTitle("Copiar dados da empresa do Firebase")
                    .setMessage("A R68 vai baixar documentos do Firebase para um banco SEPARADO no celular. " +
                        "O banco operacional continuará bloqueado, e nenhuma alteração será enviada à nuvem. " +
                        "A transferência pode ser pausada e retomada. Mantenha o celular ligado e esta tela aberta.")
                    .setNegativeButton("Cancelar",null)
                    .setPositiveButton("Iniciar cópia",(d,w)->{
                        iniciarCopia.setEnabled(false);
                        pausarCopia.setEnabled(true);
                        guardarCopia.setEnabled(false);
                        statusCopia.setText("Iniciando leitura da empresa no Firebase…");
                        new Thread(()->{
                            String fim;
                            try {
                                fim=TechCellFirebaseRecovery.executar(
                                    getApplicationContext(),mensagem->runOnUiThread(()->{
                                        if(!isFinishing())statusCopia.setText(mensagem);
                                    }));
                            }catch(Throwable erro){
                                fim="Falha ao copiar: "+(erro.getMessage()==null?
                                    erro.getClass().getSimpleName():erro.getMessage())+
                                    "\nO que foi salvo continua disponível para retomar.";
                            }
                            final String resultado=fim;
                            runOnUiThread(()->{
                                if(isFinishing())return;
                                iniciarCopia.setEnabled(true);
                                pausarCopia.setEnabled(false);
                                guardarCopia.setEnabled(true);
                                statusCopia.setText(resultado);
                            });
                        },"TechCell-R68-BackupFirestore").start();
                    }).show();
            });
            pausarCopia.setOnClickListener(v->{
                TechCellFirebaseRecovery.pausar();
                statusCopia.setText("Pausa solicitada. O lote atual será finalizado com segurança.");
            });
            conferirCopia.setOnClickListener(v->{
                statusCopia.setText(TechCellFirebaseRecovery.resumo(getApplicationContext()));
            });
            guardarCopia.setOnClickListener(v->solicitarExportacaoCopiaFirestore());

            root.addView(aviso);
            setContentView(scroll);
            return;
        }

        if(modoTeste()){
            TechCellDeveloperTestMode.Estado teste=TechCellDeveloperTestMode.estado(this);
            TechCellAccess.Sessao sessao=TechCellAccess.sessao(this);
            TextView sub=text("MODO DE TESTE DO DESENVOLVEDOR",14,true);sub.setTextColor(TechCellUi.ORANGE);sub.setGravity(Gravity.CENTER);sub.setPadding(0,dp(4),0,dp(12));root.addView(sub);

            LinearLayout aviso=TechCellUi.card(this);aviso.setLayoutParams(TechCellUi.fullCardParams(this,8));
            TextView at=text("🧪  TESTE ISOLADO • "+TechCellAccess.perfilExibicao(sessao.perfil),15,true);at.setTextColor(TechCellUi.ORANGE);aviso.addView(at);
            TextView ad=text("Empresa: "+teste.empresaNome+"\nUsuário simulado: "+sessao.nome+(sessao.email==null||sessao.email.isEmpty()?"":"\n"+sessao.email),12,false);ad.setTextColor(TechCellUi.MUTED);ad.setPadding(0,dp(5),0,0);aviso.addView(ad);
            TextView seguro=text("A conta Firebase continua sendo a sua conta Desenvolvedor. A base usada neste teste é temporária e as alterações não são enviadas para a empresa.",11,true);seguro.setTextColor(TechCellUi.GREEN);seguro.setPadding(0,dp(8),0,0);aviso.addView(seguro);root.addView(aviso);

            LinearLayout gestao=modulo("🏪","Gestão Tech Cell","Menus e permissões exatamente do perfil que você está simulando.",true);
            Button abrirGestao=(Button)gestao.getTag();abrirGestao.setText("Testar gestão como "+TechCellAccess.perfilExibicao(sessao.perfil)+"  →");abrirGestao.setOnClickListener(v->startActivity(new Intent(this,GestaoActivity.class)));gestao.setOnClickListener(v->abrirGestao.performClick());root.addView(gestao);

            LinearLayout caixa=modulo("💵","Caixa da Loja","Operação local no banco temporário deste teste.",false);
            Button abrirCaixa=(Button)caixa.getTag();abrirCaixa.setOnClickListener(v->startActivity(new Intent(this,MainActivity.class)));caixa.setOnClickListener(v->abrirCaixa.performClick());root.addView(caixa);

            LinearLayout nota=TechCellUi.card(this);nota.setLayoutParams(TechCellUi.fullCardParams(this,8));
            TextView nt=text("Proteção do teste",12,true);nt.setTextColor(TechCellUi.BLUE);nota.addView(nt);
            TextView nd=text("Nuvem, cadastro real de usuários e autorizações de aparelhos ficam fora deste ambiente de teste para evitar alterar a operação do cliente sem querer.",11,false);nd.setTextColor(TechCellUi.MUTED);nd.setPadding(0,dp(4),0,0);nota.addView(nd);root.addView(nota);

            Button voltarDev=new Button(this);voltarDev.setText("←  SAIR DO TESTE E VOLTAR AO DESENVOLVEDOR");voltarDev.setAllCaps(false);TechCellUi.stylePrimary(this,voltarDev,TechCellUi.BLUE);
            voltarDev.setOnClickListener(v->sairDoTeste());
            LinearLayout.LayoutParams vp=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(54));vp.setMargins(0,dp(7),0,0);root.addView(voltarDev,vp);

            setContentView(scroll);return;
        }

        if(modoDeveloper()){
            TechCellDeveloperAccess.Estado dev=TechCellDeveloperAccess.local(this);
            TextView sub=text("Administração global da plataforma",14,false);sub.setTextColor(TechCellUi.MUTED);sub.setGravity(Gravity.CENTER);sub.setPadding(0,dp(4),0,dp(12));root.addView(sub);

            LinearLayout user=TechCellUi.card(this);user.setLayoutParams(TechCellUi.fullCardParams(this,8));
            user.addView(text("🛠  "+(dev.nome==null||dev.nome.isEmpty()?"Desenvolvedor":dev.nome),15,true));
            String email="";try{if(TechCellCloudSync.auth(this).getCurrentUser()!=null&&TechCellCloudSync.auth(this).getCurrentUser().getEmail()!=null)email=TechCellCloudSync.auth(this).getCurrentUser().getEmail();}catch(Throwable ignored){}
            TextView ud=text(email+"  •  DESENVOLVEDOR DA PLATAFORMA",11,false);ud.setTextColor(TechCellUi.BLUE);ud.setPadding(0,dp(3),0,0);user.addView(ud);root.addView(user);

            LinearLayout painel=modulo("🛠","Painel do Desenvolvedor","Todas as empresas, licenças Master, planos, licenças Caixa e modo de teste.",true);
            Button abrir=(Button)painel.getTag();abrir.setText("Administrar plataforma  →");abrir.setOnClickListener(v->startActivity(new Intent(this,TechCellDeveloperActivity.class)));painel.setOnClickListener(v->abrir.performClick());root.addView(painel);

            Button sair=new Button(this);sair.setText("Sair do Desenvolvedor / entrar na loja");sair.setAllCaps(false);TechCellUi.styleSecondary(this,sair);
            sair.setOnClickListener(v->{
                try{TechCellCloudSync.auth(this).signOut();}catch(Throwable ignored){}
                TechCellDeveloperAccess.limpar(this);TechCellBackgroundSync.parar(this);abrindoLogin=false;abrirOuRenderizar();
            });
            LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(50));sp.setMargins(0,dp(6),0,0);root.addView(sair,sp);

            TextView safe=text("Modo Desenvolvedor ativo • operação das lojas isolada deste acesso",12,true);safe.setTextColor(TechCellUi.GREEN);safe.setGravity(Gravity.CENTER);safe.setBackground(TechCellUi.solid(this,TechCellUi.PALE_GREEN,12));safe.setPadding(dp(12),dp(11),dp(12),dp(11));root.addView(safe,TechCellUi.fullCardParams(this,16));
            setContentView(scroll);return;
        }

        TextView sub=text("Operação da loja em um só lugar",14,false);sub.setTextColor(TechCellUi.MUTED);sub.setGravity(Gravity.CENTER);sub.setPadding(0,dp(4),0,dp(12));root.addView(sub);
        boolean cloud=TechCellAccess.controleAtivo(this);
        TechCellAccess.Sessao sessao=TechCellAccess.sessao(this);
        if(cloud&&sessao.valida){
            LinearLayout user=TechCellUi.card(this);user.setLayoutParams(TechCellUi.fullCardParams(this,8));
            TextView ut=text("👤  "+sessao.nome,14,true);user.addView(ut);
            TextView ud=text(sessao.email+"  •  "+TechCellAccess.perfilExibicao(sessao.perfil),11,false);ud.setTextColor(TechCellUi.MUTED);ud.setPadding(0,dp(3),0,dp(7));user.addView(ud);
            Button trocar=new Button(this);trocar.setText("Trocar usuário");trocar.setTextSize(13);TechCellUi.styleSecondary(this,trocar);trocar.setOnClickListener(v->{TechCellAccess.encerrar(this);TechCellDeveloperAccess.limpar(this);abrindoLogin=false;abrirOuRenderizar();});
            user.addView(trocar,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(42)));root.addView(user);
        }

        LinearLayout devLogin=modulo("🛠","Acesso do Desenvolvedor","Login separado para administrar toda a plataforma. Não usa a conta Master da loja.",false);
        Button abrirDev=(Button)devLogin.getTag();abrirDev.setText("Entrar como Desenvolvedor  →");abrirDev.setOnClickListener(v->startActivityForResult(new Intent(this,TechCellDeveloperLoginActivity.class),REQ_DEVELOPER));devLogin.setOnClickListener(v->abrirDev.performClick());root.addView(devLogin);

        if(!ctx.configurado){
            LinearLayout remoto=modulo("☁","Entrar pela internet","Aparelho novo: login + autorização do Master antes de baixar os dados.",true);
            Button abrir=(Button)remoto.getTag();abrir.setText("Conectar à empresa  →");abrir.setOnClickListener(v->startActivityForResult(new Intent(this,TechCellCloudFirstLoginActivity.class),REQ_LOGIN));
            remoto.setOnClickListener(v->abrir.performClick());root.addView(remoto);
        }

        LinearLayout gestao=modulo("🏪","Gestão Tech Cell","PDV e módulos liberados para o nível do usuário.",ctx.configurado);
        Button abrirGestao=(Button)gestao.getTag();abrirGestao.setOnClickListener(v->startActivity(new Intent(this,GestaoActivity.class)));gestao.setOnClickListener(v->abrirGestao.performClick());root.addView(gestao);

        if((!cloud&&ctx.configurado)||TechCellAccess.podeAdministrar(this)){
            LinearLayout nuvem=modulo("☁","Nuvem Tech Cell","Empresa, sincronização e configuração da nuvem.",false);
            Button abrirNuvem=(Button)nuvem.getTag();abrirNuvem.setOnClickListener(v->startActivity(new Intent(this,TechCellCloudActivity.class)));nuvem.setOnClickListener(v->abrirNuvem.performClick());root.addView(nuvem);
        }

        if(cloud&&TechCellAccess.podeAdministrar(this)){
            LinearLayout usuarios=modulo("👥","Usuários / Acessos","Cadastrar, bloquear e configurar permissões de Master, Gerente ou Caixa.",false);
            Button abrir=(Button)usuarios.getTag();abrir.setOnClickListener(v->startActivity(new Intent(this,TechCellUsuariosActivity.class)));usuarios.setOnClickListener(v->abrir.performClick());root.addView(usuarios);

            LinearLayout aparelhos=modulo("📱","Dispositivos / Autorizações","Aprovar, negar ou bloquear aparelhos que tentam entrar na empresa.",false);
            Button abrirA=(Button)aparelhos.getTag();abrirA.setOnClickListener(v->startActivity(new Intent(this,TechCellDeviceApprovalsActivity.class)));aparelhos.setOnClickListener(v->abrirA.performClick());root.addView(aparelhos);
        }

        LinearLayout caixa=modulo("💵","Caixa da Loja","Caixa atual preservado para lançamentos e fechamento.",false);
        Button abrirCaixa=(Button)caixa.getTag();abrirCaixa.setOnClickListener(v->startActivity(new Intent(this,MainActivity.class)));caixa.setOnClickListener(v->abrirCaixa.performClick());root.addView(caixa);

        String rodape=!ctx.configurado?"Aparelho novo • login + autorização do Master":(cloud?"Controle de acesso ativo • operação local continua disponível sem internet":"Ambiente local • ative a nuvem quando desejar acesso remoto");
        TextView safe=text(rodape,12,true);safe.setTextColor(TechCellUi.GREEN);safe.setGravity(Gravity.CENTER);safe.setBackground(TechCellUi.solid(this,TechCellUi.PALE_GREEN,12));safe.setPadding(dp(12),dp(11),dp(12),dp(11));
        root.addView(safe,TechCellUi.fullCardParams(this,16));setContentView(scroll);
    }

    private void sairDoTeste(){
        new AlertDialog.Builder(this).setTitle("Voltar ao Desenvolvedor?")
                .setMessage("As alterações feitas neste teste serão descartadas e sua conta Desenvolvedor continuará conectada.")
                .setPositiveButton("VOLTAR AO DESENVOLVEDOR",(d,w)->{
                    TechCellDeveloperTestMode.sair(getApplicationContext());
                    abrindoLogin=false;abrirOuRenderizar();
                })
                .setNegativeButton("Continuar testando",null).show();
    }

    @Override public void onBackPressed(){
        if(modoTeste()){sairDoTeste();return;}
        super.onBackPressed();
    }
}
