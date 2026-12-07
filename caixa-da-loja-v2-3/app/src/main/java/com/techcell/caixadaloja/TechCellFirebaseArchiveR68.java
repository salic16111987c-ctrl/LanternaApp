package com.techcell.caixadaloja;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Base64;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.AggregateSource;
import com.google.firebase.firestore.Blob;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldPath;
import com.google.firebase.firestore.GeoPoint;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.QueryDocumentSnapshot;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.firestore.Source;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Date;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * R68: arquivo isolado de documentos do Firebase em SQLite PRIVADO DE RECUPERACAO.
 *
 * PROTECOES:
 * - Firestore somente leitura (get/count, SEM set/update/delete)
 * - banco comercial gestao_techcell.db somente leitura para verificacao
 * - banco arquivado separado do comercial; nao libera vendas/sincronizacao
 * - recuperavel por pagina de 100 documentos; evita puxar 20 mil vendas em RAM
 * - nenhuma conta, senha, empresa ou usuario e criado
 *
 * A etapa posterior (NAO IMPLEMENTADA AQUI) reconciliara o arquivo com
 * o banco comercial, apos auditoria integral e confirmacao.
 */
public final class TechCellFirebaseArchiveR68 {
    private static final AtomicBoolean EM_ANDAMENTO = new AtomicBoolean(false);
    private static final int LOTE = 100;
    // Cada acionamento tem teto; o aparelho Caixa tambem consome a mesma cota.
    // Nao e uma garantia de quota: o uso dos outros dispositivos continua contando.
    private static final int MAX_DOCUMENTOS_POR_ETAPA = 2000;
    // Limite CONSERVADOR deste aplicativo; nao garante cota dos outros aparelhos.
    private static final int MAX_DOCUMENTOS_POR_DIA = 8000;
    private static final String PREF_QUOTA = "techcell_firebase_archive_quota_r69";

    private static final class Orçamento {
        int restantes;
        int recuperados = 0;
        boolean limiteAtingido = false;
        Orçamento(Context app) {
            restantes=Math.max(0,Math.min(MAX_DOCUMENTOS_POR_ETAPA,
                MAX_DOCUMENTOS_POR_DIA - leiturasNoDia(app)));
        }
    }

    private static String diaPacifico() {
        return new SimpleDateFormat("yyyy-MM-dd",Locale.ROOT)
            {{setTimeZone(TimeZone.getTimeZone("America/Los_Angeles"));}}
            .format(new Date());
    }

    private static int leiturasNoDia(Context context) {
        SharedPreferences p=context.getApplicationContext()
                .getSharedPreferences(PREF_QUOTA,Context.MODE_PRIVATE);
        String dia=diaPacifico();
        return dia.equals(p.getString("dia_leitura","")) ?
            Math.max(0,p.getInt("documentos_hoje",0)) : 0;
    }

    private static void contabilizarLeitura(Context context,int n) {
        if(n<=0)return;
        int atual=leiturasNoDia(context);
        context.getApplicationContext().getSharedPreferences(PREF_QUOTA,Context.MODE_PRIVATE)
            .edit().putString("dia_leitura",diaPacifico())
            .putInt("documentos_hoje",atual+n).commit();
    }


    /** Proibe repetir consulta apos um erro de cota ate a proxima renovacao estimada. */
    public static String estadoCota(Context context) {
        long ate = context.getApplicationContext().getSharedPreferences(PREF_QUOTA,Context.MODE_PRIVATE)
                .getLong("bloqueado_ate",0L);
        if (ate <= System.currentTimeMillis()) {
            if(leiturasNoDia(context)>=MAX_DOCUMENTOS_POR_DIA)
                return "Limite de seguranca da recuperacao atingido: "+
                        MAX_DOCUMENTOS_POR_DIA+" documentos baixados neste dia. "+
                        "Retome apos a renovacao diaria do horario do Pacifico. "+
                        "O Caixa continua usando o mesmo Firebase.";
            return "";
        }
        return "O Firestore informou cota excedida. Novas leituras suspensas ate aproximadamente " +
                new SimpleDateFormat("dd/MM/yyyy HH:mm",new Locale("pt","BR"))
                        .format(new Date(ate)) +
                ". O periodo depende da quota especifica do projeto.";
    }

    private static long proximaRenovacao() {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("America/Los_Angeles"));
        c.add(Calendar.DAY_OF_YEAR,1);
        c.set(Calendar.HOUR_OF_DAY,0);
        c.set(Calendar.MINUTE,15);
        c.set(Calendar.SECOND,0);
        c.set(Calendar.MILLISECOND,0);
        return c.getTimeInMillis();
    }

    private static boolean erroDeCota(Throwable erro) {
        Throwable t = erro;
        int i = 0;
        while (t != null && i++ < 12) {
            if (t instanceof FirebaseFirestoreException &&
                ((FirebaseFirestoreException)t).getCode()==FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED)
                return true;
            String m=t.getMessage();
            if(m!=null && (m.toLowerCase(Locale.ROOT).contains("resource_exhausted") ||
                m.toLowerCase(Locale.ROOT).contains("quota exceeded")))return true;
            if(t.getCause()==t)break;
            t=t.getCause();
        }
        return false;
    }

    private static final long TIMEOUT = 40L;
    private static final String ROOT = "techcell_empresas";
    private static final String[] COLECOES = {
        "produtos", "clientes", "fornecedores", "despesas",
        "vendas", "usuarios", "caixa_movimentos", "caixa_fechamentos",
        "caixa_meta", "vendas_entrada", "sync_tombstones", "dispositivos"
    };

    public interface Progresso {
        void informar(String texto);
    }

    private TechCellFirebaseArchiveR68() {}

    public static boolean emAndamento() { return EM_ANDAMENTO.get(); }

    private static void informar(Progresso p, String texto) {
        if (p != null) p.informar(texto);
    }

    public static String executar(Context context, Progresso progresso) throws Exception {
        if(!EM_ANDAMENTO.compareAndSet(false,true))
            throw new IllegalStateException("Uma copia do Firebase ja esta em andamento.");
        try {
            String bloqueio = estadoCota(context);
            if(!bloqueio.isEmpty()) throw new IllegalStateException(bloqueio);
            return executarInterno(context,progresso);
        } catch(Exception e) {
            if(erroDeCota(e)) {
                context.getApplicationContext().getSharedPreferences(PREF_QUOTA,Context.MODE_PRIVATE)
                    .edit().putLong("bloqueado_ate",proximaRenovacao()).commit();
                throw new IllegalStateException(
                    "Cota de leitura do Firebase esgotada. A copia parcial continua salva. " +
                    estadoCota(context) + " Nao tente apagar os dados ou reinstalar o aplicativo.",e);
            }
            throw e;
        } finally { EM_ANDAMENTO.set(false); }
    }

    private static String executarInterno(Context context, Progresso progresso) throws Exception {
        Context app = context.getApplicationContext();
        if (!TechCellMasterRecovery.emSeguranca(app))
            throw new IllegalStateException("A recuperacao protegida nao esta ativa. Nada foi importado.");
        if (!TechCellAccess.podeAdministrar(app))
            throw new IllegalStateException("Somente o Master autenticado pode arquivar os dados da empresa.");

        FirebaseUser user = TechCellCloudSync.auth(app).getCurrentUser();
        if (user == null || user.getUid() == null)
            throw new IllegalStateException("Login do Firebase indisponivel.");
        TechCellAccess.Sessao sessao = TechCellAccess.sessao(app);
        if (!user.getUid().equals(sessao.uid))
            throw new IllegalStateException("A identidade autenticada nao coincide com o Master.");

        GestaoDbHelper helper = new GestaoDbHelper(app);
        GestaoDbHelper.SyncContext ctx;
        try {
            ctx = helper.getSyncContext();
            if (!ctx.configurado || !"MASTER".equalsIgnoreCase(ctx.papelDispositivo))
                throw new IllegalStateException("Este aparelho nao foi confirmado como Master.");
        } finally { helper.close(); }

        String empresaId = ctx.empresaUuid == null ? "" : ctx.empresaUuid.trim();
        if (empresaId.isEmpty()) throw new IllegalStateException("Empresa original nao identificada.");

        DocumentReference empresa = TechCellCloudSync.firestore(app)
                .collection(ROOT).document(empresaId);
        informar(progresso, "Conferindo a empresa e o proprietario no Firebase...");
        DocumentSnapshot principal = Tasks.await(empresa.get(Source.SERVER), TIMEOUT, TimeUnit.SECONDS);
        if (!principal.exists() || !user.getUid().equals(texto(principal.get("owner_uid"))))
            throw new IllegalStateException("O servidor nao confirmou a propriedade da empresa. Nenhum documento copiado.");

        File arquivo = arquivo(app);
        SQLiteDatabase stage = SQLiteDatabase.openOrCreateDatabase(arquivo, null);
        try {
            criarEstrutura(stage);
            verificarVinculo(stage, empresaId, user.getUid());
            salvarDocumentoEmpresa(stage, principal);
            Orçamento limite = new Orçamento(app);
            for (String colecao : COLECOES) {
                if (Thread.currentThread().isInterrupted())
                    throw new InterruptedException("Copia interrompida. Progresso anterior preservado.");
                importarColecao(stage, empresa, colecao, progresso, limite, app);
                if (limite.limiteAtingido) {
                    informar(progresso,"Etapa concluida: "+limite.recuperados+
                            " documentos nesta tentativa. Retome pelo mesmo botao com cota disponivel.");
                    return relatorio(stage, empresaId, user.getUid(), false);
                }
            }
            conferirArquivo(stage, empresa, progresso);
            informar(progresso, "Arquivo isolado completo. Nenhum dado foi enviado ao Firebase.");
            return relatorio(stage, empresaId, user.getUid(), true);
        } finally { stage.close(); }
    }

    public static String consultarStatus(Context context) {
        Context app = context.getApplicationContext();
        if (!TechCellMasterRecovery.emSeguranca(app))
            return "Recuperacao protegida nao esta ativa.";
        String pausa = estadoCota(app);
        File arq = arquivo(app);
        if (!arq.isFile()) return "A copia do Firebase ainda nao foi iniciada.\n" +
                "O banco comercial permanece bloqueado e intacto.";
        SQLiteDatabase stage = null;
        try {
            stage = SQLiteDatabase.openDatabase(arq.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
            GestaoDbHelper helper = new GestaoDbHelper(app);
            GestaoDbHelper.SyncContext ctx;
            try { ctx = helper.getSyncContext(); } finally { helper.close(); }
            FirebaseUser user = TechCellCloudSync.auth(app).getCurrentUser();
            if (user == null) return "Autenticacao necessaria para consultar o arquivo.";
            return (pausa.isEmpty()?"":pausa+"\n\n")+
                    relatorio(stage, ctx.empresaUuid, user.getUid(), false);
        } catch (Exception e) {
            return "Nao foi possivel consultar a copia: " + erro(e);
        } finally { if (stage != null) stage.close(); }
    }

    /** Verificacao exclusivamente local para diferenciar arquivo completo de etapa parcial. */
    public static boolean arquivoCompleto(Context context) {
        Context app=context.getApplicationContext();
        File file=arquivo(app);
        if(!file.isFile())return false;
        SQLiteDatabase db=null;
        try{
            db=SQLiteDatabase.openDatabase(file.getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY);
            GestaoDbHelper helper=new GestaoDbHelper(app);
            GestaoDbHelper.SyncContext ctx;
            try{ctx=helper.getSyncContext();}finally{helper.close();}
            FirebaseUser user=TechCellCloudSync.auth(app).getCurrentUser();
            if(user==null)return false;
            try(Cursor c=db.rawQuery("SELECT empresa,uid FROM archive_identity WHERE id=1",null)){
                if(!c.moveToFirst() || !texto(ctx.empresaUuid).equals(c.getString(0)) ||
                    !user.getUid().equals(c.getString(1)))return false;
            }
            for(String n:COLECOES){
                try(Cursor c=db.rawQuery("SELECT terminado,total_servidor FROM archive_progresso WHERE colecao=?",
                    new String[]{n})){
                    if(!c.moveToFirst() || c.getInt(0)!=1 ||
                        contar(db,n)!=c.getLong(1))return false;
                }
            }
            return true;
        }catch(Exception e){return false;}
        finally{if(db!=null)db.close();}
    }

    /**
     * Arquivo ja concluido para copia externa. Faz checkpoint ANTES da leitura
     * para que o unico arquivo SQLite seja exportavel sem WAL aberto.
     * O arquivo contem dados privados; guardar de forma segura.
     */
    public static File prepararExportacao(Context context) throws Exception {
        Context app=context.getApplicationContext();
        if(EM_ANDAMENTO.get()) throw new IllegalStateException(
                "Termine a copia do Firebase antes de exportar.");
        if(!TechCellMasterRecovery.emSeguranca(app) || !TechCellAccess.podeAdministrar(app))
            throw new IllegalStateException("Login Master e recuperacao protegida obrigatorios.");
        File file=arquivo(app);
        if(!file.isFile()) throw new IllegalStateException("Nenhum arquivo de recuperacao encontrado.");
        SQLiteDatabase db=SQLiteDatabase.openDatabase(file.getAbsolutePath(),null,SQLiteDatabase.OPEN_READWRITE);
        try {
            long completos=0;
            for(String n:COLECOES){
                try(Cursor c=db.rawQuery("SELECT terminado FROM archive_progresso WHERE colecao=?",
                        new String[]{n})){
                    if(c.moveToFirst() && c.getInt(0)==1) completos++;
                }
            }
            if(completos!=COLECOES.length)
                throw new IllegalStateException("A copia ainda esta incompleta; retome antes de exportar.");
            try(Cursor c=db.rawQuery("PRAGMA wal_checkpoint(FULL)",null)){
                if(c.moveToFirst() && c.getInt(0)!=0)
                    throw new IllegalStateException("Nao foi possivel consolidar a copia. Tente novamente.");
            }
            try(Cursor c=db.rawQuery("PRAGMA quick_check",null)){
                if(!c.moveToFirst() || !"ok".equalsIgnoreCase(c.getString(0)))
                    throw new IllegalStateException("A copia nao passou no teste SQLite.");
            }
        } finally { db.close(); }
        return file;
    }

    private static File arquivo(Context app) {
        File dir = new File(app.getFilesDir(), "techcell_master_recovery");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, "firebase_archive_r68.sqlite");
    }

    private static void criarEstrutura(SQLiteDatabase stage) {
        stage.execSQL("CREATE TABLE IF NOT EXISTS archive_identity (" +
                "id INTEGER PRIMARY KEY CHECK(id=1), empresa TEXT NOT NULL, uid TEXT NOT NULL)");
        stage.execSQL("CREATE TABLE IF NOT EXISTS archive_docs (" +
                "colecao TEXT NOT NULL, documento TEXT NOT NULL, json TEXT NOT NULL," +
                "PRIMARY KEY (colecao, documento))");
        stage.execSQL("CREATE TABLE IF NOT EXISTS archive_progresso (" +
                "colecao TEXT PRIMARY KEY, ultimo_documento TEXT NOT NULL DEFAULT ''," +
                "terminado INTEGER NOT NULL DEFAULT 0, total_servidor INTEGER NOT NULL DEFAULT 0)");
    }

    private static void verificarVinculo(SQLiteDatabase stage, String empresaId, String uid) {
        try (Cursor c = stage.rawQuery(
                "SELECT empresa, uid FROM archive_identity WHERE id=1",null)) {
            if (c.moveToFirst()) {
                if (!empresaId.equals(c.getString(0)) || !uid.equals(c.getString(1)))
                    throw new IllegalStateException(
                        "Existe copia de outra empresa/conta. Arquivo anterior preservado, operacao bloqueada.");
            } else {
                ContentValues v = new ContentValues();
                v.put("id",1);v.put("empresa",empresaId);v.put("uid",uid);
                if (stage.insertOrThrow("archive_identity",null,v) != 1)
                    throw new IllegalStateException("Nao foi possivel identificar o arquivo.");
            }
        }
    }

    private static void salvarDocumentoEmpresa(SQLiteDatabase stage, DocumentSnapshot doc) throws Exception {
        stage.beginTransaction();
        try {
            gravar(stage,"_empresa",doc.getId(),doc.getData());
            stage.setTransactionSuccessful();
        } finally { stage.endTransaction(); }
    }

    private static int importarColecao(SQLiteDatabase stage, DocumentReference empresa,
                                      String nome, Progresso progresso, Orçamento limite, Context app) throws Exception {
        if(limite.restantes<=0) {
            limite.limiteAtingido=true;
            return (int)Math.min(contar(stage,nome),Integer.MAX_VALUE);
        }
        long esperado = Tasks.await(empresa.collection(nome).count().get(AggregateSource.SERVER),
                TIMEOUT, TimeUnit.SECONDS).getCount();

        String cursor = "";
        boolean terminado = false;
        try (Cursor c = stage.rawQuery(
                "SELECT ultimo_documento,terminado FROM archive_progresso WHERE colecao=?",
                new String[]{nome})) {
            if (c.moveToFirst()) { cursor=c.getString(0);terminado=c.getInt(1)==1; }
        }
        long atual = contar(stage,nome);
        if (terminado && atual==esperado) {
            informar(progresso,nome+": "+atual+" ja copiados e conferidos.");
            return (int)Math.min(atual,Integer.MAX_VALUE);
        }
        if (terminado) {
            // Se o numero de documentos mudou, recopia desde o comeco e
            // revalida. Nunca exclui dados ja arquivados automaticamente.
            cursor="";
            terminado=false;
        }

        while (!terminado) {
            if (Thread.currentThread().isInterrupted())
                throw new InterruptedException("Importacao interrompida; progresso salvo.");
            if(limite.restantes<=0) {
                limite.limiteAtingido=true;
                return (int)Math.min(contar(stage,nome),Integer.MAX_VALUE);
            }
            int tamanhoPagina=Math.min(LOTE,limite.restantes);
            Query query = empresa.collection(nome)
                    .orderBy(FieldPath.documentId())
                    .limit(tamanhoPagina);
            if (cursor != null && !cursor.isEmpty())
                query = query.startAfter(cursor);
            QuerySnapshot pagina = Tasks.await(query.get(Source.SERVER),TIMEOUT,TimeUnit.SECONDS);
            // Conta documentos efetivamente lidos, mesmo se a gravacao local falhar.
            contabilizarLeitura(app,pagina.size());

            String ultimo = cursor;
            stage.beginTransaction();
            try {
                for (QueryDocumentSnapshot doc : pagina) {
                    gravar(stage,nome,doc.getId(),doc.getData());
                    ultimo=doc.getId();
                }
                terminado=pagina.size()<tamanhoPagina;
                ContentValues ponto = new ContentValues();
                ponto.put("colecao",nome);
                ponto.put("ultimo_documento",ultimo==null?"":ultimo);
                ponto.put("terminado",terminado?1:0);
                ponto.put("total_servidor",esperado);
                stage.insertWithOnConflict("archive_progresso",null,ponto,SQLiteDatabase.CONFLICT_REPLACE);
                stage.setTransactionSuccessful();
            } finally { stage.endTransaction(); }

            limite.restantes-=pagina.size();
            limite.recuperados+=pagina.size();
            cursor=ultimo;
            atual=contar(stage,nome);
            informar(progresso,"Baixando "+nome+": "+atual+" / "+esperado+
                " | etapa "+limite.recuperados+" / "+MAX_DOCUMENTOS_POR_ETAPA);
            if(!terminado && limite.restantes<=0) {
                limite.limiteAtingido=true;
                return (int)Math.min(atual,Integer.MAX_VALUE);
            }
        }

        long finalServidor=Tasks.await(empresa.collection(nome).count().get(AggregateSource.SERVER),
                TIMEOUT,TimeUnit.SECONDS).getCount();
        atual=contar(stage,nome);
        if (atual!=finalServidor || finalServidor!=esperado) {
            ContentValues p = new ContentValues();
            p.put("terminado",0);
            p.put("ultimo_documento","");
            stage.update("archive_progresso",p,"colecao=?",new String[]{nome});
            throw new IllegalStateException(
                "A colecao "+nome+" mudou durante o download ("+atual+
                " no arquivo; "+finalServidor+" na nuvem). Nenhum dado comercial foi alterado. " +
                "Execute novamente para conferir.");
        }
        return (int)Math.min(atual,Integer.MAX_VALUE);
    }

    private static void gravar(SQLiteDatabase stage, String colecao, String doc,
                              Map<String,Object> dados) throws Exception {
        if (dados == null) throw new IllegalStateException(
                "Documento sem dados: "+colecao+" / "+doc);
        ContentValues v=new ContentValues();
        v.put("colecao",colecao);
        v.put("documento",doc);
        v.put("json",serializar(dados).toString());
        if (stage.insertWithOnConflict("archive_docs",null,v,SQLiteDatabase.CONFLICT_REPLACE)<0)
            throw new IllegalStateException("Nao foi possivel copiar documento de "+colecao);
    }

    private static long contar(SQLiteDatabase db,String nome) {
        try(Cursor c=db.rawQuery(
                "SELECT COUNT(*) FROM archive_docs WHERE colecao=?",new String[]{nome})) {
            return c.moveToFirst()?c.getLong(0):0;
        }
    }

    private static void conferirArquivo(SQLiteDatabase stage,DocumentReference empresa,
                                        Progresso progresso) throws Exception {
        informar(progresso,"Verificando integridade do arquivo SQLite...");
        try(Cursor c=stage.rawQuery("PRAGMA quick_check",null)) {
            if(!c.moveToFirst() || !"ok".equalsIgnoreCase(c.getString(0)))
                throw new IllegalStateException("Falha de integridade da copia. Nada foi importado no banco comercial.");
        }
        for(String nome:COLECOES) {
            long esperado=Tasks.await(empresa.collection(nome).count().get(AggregateSource.SERVER),
                TIMEOUT,TimeUnit.SECONDS).getCount();
            if (contar(stage,nome)!=esperado) throw new IllegalStateException(
                "Conferencia final falhou em "+nome+". Refaca a copia protegida.");
            try(Cursor c=stage.rawQuery(
                "SELECT terminado FROM archive_progresso WHERE colecao=?",new String[]{nome})) {
                if(!c.moveToFirst() || c.getInt(0)!=1)
                    throw new IllegalStateException("Copia de "+nome+" incompleta.");
            }
        }
    }

    private static String relatorio(SQLiteDatabase stage,String empresa,String uid,boolean concluida) {
        try(Cursor id=stage.rawQuery("SELECT empresa,uid FROM archive_identity WHERE id=1",null)){
            if(!id.moveToFirst() || !texto(empresa).equals(id.getString(0)) ||
                    !texto(uid).equals(id.getString(1)))
                return "Arquivo pertence a outra empresa ou conta. Acesso negado.";
        }
        StringBuilder out=new StringBuilder();
        out.append("R69 - COPIA ISOLADA DO FIREBASE\n");
        out.append("Nao e o banco comercial do Caixa.\n");
        out.append("Firebase nao sofreu alteracoes.\n");
        for(String nome:COLECOES) {
            out.append(nome).append(": ").append(contar(stage,nome));
            try(Cursor c=stage.rawQuery("SELECT terminado,total_servidor FROM archive_progresso WHERE colecao=?",
                    new String[]{nome})) {
                if(c.moveToFirst())out.append(c.getInt(0)==1?" [copiado]":" [parcial]")
                        .append(" / nuvem ").append(c.getLong(1));
            }
            out.append("\n");
        }
        out.append("Config empresa: ").append(contar(stage,"_empresa")).append("\n");
        out.append(concluida?"\nCOPIA FINALIZADA E CONTAGENS CONFERIDAS.\n":
                    "\nProgresso salvo; copiar novamente retoma do ponto anterior.\n");
        out.append("IMPORTANTE: totais nao validam valores das vendas ou estoque.\n");
        out.append("Vendas, sincronizacao e acesso comercial permanecem bloqueados.\n");
        return out.toString();
    }

    private static JSONObject serializar(Map<String,Object> dados) throws Exception {
        JSONObject obj=new JSONObject();
        for(Map.Entry<String,Object> e:dados.entrySet())
            obj.put(e.getKey(),valor(e.getValue()));
        return obj;
    }

    private static Object valor(Object item) throws Exception {
        if(item==null)return JSONObject.NULL;
        if(item instanceof Timestamp){
            Timestamp t=(Timestamp)item;
            return new JSONObject().put("__techcell_tipo","timestamp")
                    .put("segundos",t.getSeconds()).put("nanos",t.getNanoseconds());
        }
        if(item instanceof Date){
            return new JSONObject().put("__techcell_tipo","date")
                    .put("millis",((Date)item).getTime());
        }
        if(item instanceof Blob) {
            return new JSONObject().put("__techcell_tipo","blob")
                    .put("base64",Base64.encodeToString(((Blob)item).toBytes(),Base64.NO_WRAP));
        }
        if(item instanceof GeoPoint) {
            GeoPoint p=(GeoPoint)item;
            return new JSONObject().put("__techcell_tipo","geo")
                    .put("lat",p.getLatitude()).put("lon",p.getLongitude());
        }
        if(item instanceof DocumentReference) {
            return new JSONObject().put("__techcell_tipo","reference")
                    .put("path",((DocumentReference)item).getPath());
        }
        if(item instanceof Map) {
            JSONObject obj=new JSONObject();
            for(Object x:((Map<?,?>)item).entrySet()){
                Map.Entry<?,?> e=(Map.Entry<?,?>)x;
                obj.put(String.valueOf(e.getKey()),valor(e.getValue()));
            }
            return obj;
        }
        if(item instanceof List) {
            JSONArray arr=new JSONArray();
            for(Object x:(List<?>)item)arr.put(valor(x));
            return arr;
        }
        if(item instanceof Number || item instanceof Boolean || item instanceof String)return item;
        return String.valueOf(item);
    }

    private static String texto(Object o) {return o==null?"":String.valueOf(o).trim();}
    private static String erro(Throwable e) {
        Throwable t=e;while(t.getCause()!=null&&t.getCause()!=t)t=t.getCause();
        String m=t.getMessage();return m==null?t.getClass().getSimpleName():m;
    }
}
