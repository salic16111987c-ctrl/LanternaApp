package com.techcell.caixadaloja;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.StatFs;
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
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.QueryDocumentSnapshot;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.firestore.Source;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * R68. Backup INDEPENDENTE do Firestore para SQLite local de recuperacao.
 * SOMENTE get/count no Firestore. NUNCA realiza set/update/delete.
 * O banco operacional gestao_techcell.db NAO e alterado.
 * Cada pagina + cursor sao gravados na mesma transacao, permitindo retomar.
 */
public final class TechCellFirebaseRecovery {
    public static final String DB_NAME = "techcell_firebase_resgate_r68.db";
    private static final int PAGE = 120;
    private static final long TIMEOUT = 35L;
    private static final String[] COLECOES = {
        "produtos", "clientes", "fornecedores", "despesas",
        "vendas", "usuarios", "caixa_movimentos", "caixa_fechamentos",
        "vendas_entrada", "sync_tombstones", "caixa_meta"
    };
    private static final AtomicBoolean EM_EXECUCAO = new AtomicBoolean(false);
    private static volatile boolean solicitarPausa;

    public interface Progresso {
        void informar(String mensagem);
    }

    private TechCellFirebaseRecovery() {}

    public static void pausar() { solicitarPausa = true; }
    public static boolean rodando() { return EM_EXECUCAO.get(); }

    private static SQLiteDatabase abrir(Context app) {
        SQLiteDatabase sql = app.openOrCreateDatabase(DB_NAME, Context.MODE_PRIVATE, null);
        sql.execSQL("CREATE TABLE IF NOT EXISTS resgate_docs (" +
                "colecao TEXT NOT NULL, doc_id TEXT NOT NULL, conteudo TEXT NOT NULL," +
                "lido_em INTEGER NOT NULL, PRIMARY KEY(colecao,doc_id))");
        sql.execSQL("CREATE TABLE IF NOT EXISTS resgate_estado (" +
                "colecao TEXT PRIMARY KEY, cursor TEXT NOT NULL DEFAULT ''," +
                "concluido INTEGER NOT NULL DEFAULT 0, paginas INTEGER NOT NULL DEFAULT 0)");
        sql.execSQL("CREATE TABLE IF NOT EXISTS resgate_meta (" +
                "chave TEXT PRIMARY KEY, valor TEXT NOT NULL)");
        return sql;
    }

    public static String resumo(Context context) {
        Context app = context.getApplicationContext();
        File arquivo = app.getDatabasePath(DB_NAME);
        if (!arquivo.isFile()) {
            return "Nenhuma cópia do Firebase foi iniciada neste celular.";
        }
        StringBuilder s = new StringBuilder();
        SQLiteDatabase sql = null;
        try {
            sql = abrir(app);
            s.append("CÓPIA FIREBASE R68 - BANCO SEPARADO\n");
            s.append("Empresa: ").append(abreviar(meta(sql,"empresa_uuid"))).append("\n");
            s.append("Proprietário: ").append(abreviar(meta(sql,"owner_uid"))).append("\n");
            int completos=0;
            for(String colecao: COLECOES) {
                long n=contar(sql,colecao);
                boolean feito=concluido(sql,colecao);
                if(feito) completos++;
                s.append(colecao).append(": ").append(n)
                        .append(feito?"  [baixado]":"  [pendente]").append("\n");
            }
            s.append("\nColeções concluídas: ").append(completos)
                    .append("/").append(COLECOES.length).append("\n");
            s.append("Observação: estes dados estão na cópia de recuperação, ");
            s.append("NÃO no banco comercial do PDV.\n");
            s.append("Modo protegido: vendas e envio de dados continuam bloqueados.");
        } catch (Throwable t) {
            s.append("Falha ao consultar cópia: ").append(mensagem(t));
        } finally { if (sql != null) sql.close(); }
        return s.toString();
    }

    public static String executar(Context context, Progresso progresso) throws Exception {
        if (!EM_EXECUCAO.compareAndSet(false,true))
            throw new IllegalStateException("Já existe uma recuperação em andamento.");
        solicitarPausa=false;
        SQLiteDatabase sql=null;
        try {
            Context app=context.getApplicationContext();
            if(!TechCellMasterRecovery.emSeguranca(app))
                throw new IllegalStateException("A recuperação exige o modo protegido da R67.");
            FirebaseUser usuario=TechCellCloudSync.auth(app).getCurrentUser();
            if(usuario==null || !TechCellAccess.temSessaoValida(app))
                throw new IllegalStateException("É necessário entrar na conta Master existente.");

            GestaoDbHelper helper=new GestaoDbHelper(app);
            GestaoDbHelper.SyncContext ctx;
            try { ctx=helper.getSyncContext(); }
            finally { helper.close(); }
            if(!"MASTER".equalsIgnoreCase(ctx.papelDispositivo) ||
                    ctx.empresaUuid==null || ctx.empresaUuid.trim().isEmpty())
                throw new IllegalStateException("A identificação do Master não está confirmada.");

            DocumentReference empresa=TechCellCloudSync.firestore(app)
                    .collection("techcell_empresas").document(ctx.empresaUuid);
            DocumentSnapshot doc=Tasks.await(empresa.get(Source.SERVER),TIMEOUT,TimeUnit.SECONDS);
            if(!doc.exists() || !usuario.getUid().equals(texto(doc.get("owner_uid"))))
                throw new IllegalStateException("A conta não foi confirmada como proprietária desta empresa.");

            sql=abrir(app);
            String empresaGuardada=meta(sql,"empresa_uuid");
            String donoGuardado=meta(sql,"owner_uid");
            if((!empresaGuardada.isEmpty() && !empresaGuardada.equals(ctx.empresaUuid)) ||
               (!donoGuardado.isEmpty() && !donoGuardado.equals(usuario.getUid())))
                throw new IllegalStateException("Já existe cópia de outra empresa/conta. Não será misturada.");
            sql.beginTransaction();
            try {
                definirMeta(sql,"empresa_uuid",ctx.empresaUuid);
                definirMeta(sql,"owner_uid",usuario.getUid());
                definirMeta(sql,"inicio",String.valueOf(System.currentTimeMillis()));
                sql.setTransactionSuccessful();
            } finally { sql.endTransaction(); }

            for(String colecao: COLECOES) {
                if (solicitarPausa) break;
                if(concluido(sql,colecao)) {
                    informar(progresso, colecao+" já concluída. Continuando.");
                    continue;
                }
                String cursor=cursor(sql,colecao);
                informar(progresso,"Lendo "+colecao+"… "+contar(sql,colecao)+" documentos preservados.");
                while(!solicitarPausa) {
                    // Restringe uso de armazenamento: falha sem alterar a origem.
                    StatFs espaco=new StatFs(app.getDatabasePath(DB_NAME).getParent());
                    if(espaco.getAvailableBytes()<30L*1024L*1024L)
                        throw new IllegalStateException("Pouco espaço no aparelho. Salve dados e retome mais tarde.");

                    Query q=empresa.collection(colecao)
                        .orderBy(FieldPath.documentId()).limit(PAGE);
                    if(!cursor.isEmpty()) q=q.startAfter(cursor);
                    QuerySnapshot pagina=Tasks.await(q.get(Source.SERVER),TIMEOUT,TimeUnit.SECONDS);
                    List<QueryDocumentSnapshot> documentos=pagina.getDocuments();
                    int recebidos=documentos.size();
                    String ultimo=cursor;
                    sql.beginTransaction();
                    try {
                        for(QueryDocumentSnapshot item: documentos) {
                            ContentValues v=new ContentValues();
                            v.put("colecao",colecao);
                            v.put("doc_id",item.getId());
                            v.put("conteudo",json(item.getData()).toString());
                            v.put("lido_em",System.currentTimeMillis());
                            if(sql.insertWithOnConflict("resgate_docs",null,v,
                                    SQLiteDatabase.CONFLICT_REPLACE)<0)
                                throw new IllegalStateException("Falha ao preservar "+colecao+" no SQLite.");
                            ultimo=item.getId();
                        }
                        ContentValues estado=new ContentValues();
                        estado.put("colecao",colecao);
                        estado.put("cursor",ultimo);
                        estado.put("concluido",recebidos<PAGE ? 1 : 0);
                        estado.put("paginas",paginas(sql,colecao)+1);
                        if(sql.insertWithOnConflict("resgate_estado",null,estado,
                                SQLiteDatabase.CONFLICT_REPLACE)<0)
                            throw new IllegalStateException("Falha ao registrar ponto de retomada.");
                        sql.setTransactionSuccessful();
                    } finally { sql.endTransaction(); }
                    cursor=ultimo;
                    long total=contar(sql,colecao);
                    informar(progresso,colecao+": "+total+" documentos copiados (somente leitura da nuvem).");
                    if(recebidos<PAGE) break;
                }
            }
            StringBuilder fechamento=new StringBuilder(resumo(app));
            if(!solicitarPausa) {
                fechamento.append("\n\nCONFERÊNCIA DE TOTAIS NO SERVIDOR:\n");
                boolean tudoIgual=true;
                for(String c:COLECOES) {
                    try{
                        long n=Tasks.await(empresa.collection(c).count()
                                .get(AggregateSource.SERVER),TIMEOUT,TimeUnit.SECONDS).getCount();
                        long local=contar(sql,c);
                        boolean igual=concluido(sql,c) && n==local;
                        fechamento.append(c).append(": nuvem=").append(n)
                                .append(" / cópia=").append(local)
                                .append(igual?" [contagem confere]":" [revisar]").append("\n");
                        if(!igual) tudoIgual=false;
                    }catch(Exception erro) {
                        tudoIgual=false;
                        fechamento.append(c).append(": NÃO VERIFICADO: ").append(mensagem(erro)).append("\n");
                    }
                }
                if(tudoIgual) {
                    definirMeta(sql,"contagens_conferidas_em",String.valueOf(System.currentTimeMillis()));
                    fechamento.append("\nAs contagens coincidem neste instante. Isso NÃO garante");
                    fechamento.append(" igualdade de conteúdo, saldos ou vendas.\n");
                } else {
                    fechamento.append("\nHá diferenças ou consulta incompleta. A origem pode estar");
                    fechamento.append(" mudando durante a cópia. Não liberar operação.\n");
                }
            } else {
                fechamento.append("\nPAUSADO: toque em Retomar para continuar do último lote gravado.");
            }
            informar(progresso,fechamento.toString());
            return fechamento.toString();
        } finally {
            if(sql!=null)sql.close();
            EM_EXECUCAO.set(false);
            solicitarPausa=false;
        }
    }

    private static void informar(Progresso cb,String s) {
        if(cb!=null)cb.informar(s);
    }

    private static String meta(SQLiteDatabase db,String key) {
        try(Cursor c=db.rawQuery("SELECT valor FROM resgate_meta WHERE chave=?",new String[]{key})) {
            return c.moveToFirst() ? c.getString(0) : "";
        }
    }
    private static void definirMeta(SQLiteDatabase db,String key,String valor) {
        ContentValues v=new ContentValues();v.put("chave",key);v.put("valor",valor);
        if(db.insertWithOnConflict("resgate_meta",null,v,SQLiteDatabase.CONFLICT_REPLACE)<0)
            throw new IllegalStateException("Erro ao registrar metadados.");
    }
    private static long contar(SQLiteDatabase db,String col) {
        try(Cursor c=db.rawQuery("SELECT COUNT(*) FROM resgate_docs WHERE colecao=?",
                new String[]{col})) {return c.moveToFirst()?c.getLong(0):0;}
    }
    private static boolean concluido(SQLiteDatabase db,String col) {
        try(Cursor c=db.rawQuery("SELECT concluido FROM resgate_estado WHERE colecao=?",
                new String[]{col})) {return c.moveToFirst() && c.getInt(0)==1;}
    }
    private static int paginas(SQLiteDatabase db,String col) {
        try(Cursor c=db.rawQuery("SELECT paginas FROM resgate_estado WHERE colecao=?",
                new String[]{col})) {return c.moveToFirst()?c.getInt(0):0;}
    }
    private static String cursor(SQLiteDatabase db,String col) {
        try(Cursor c=db.rawQuery("SELECT cursor FROM resgate_estado WHERE colecao=?",
                new String[]{col})) {return c.moveToFirst()?c.getString(0):"";}
    }

    private static JSONObject json(Map<String,Object> dados) throws Exception {
        JSONObject j=new JSONObject();
        for(Map.Entry<String,Object> e:dados.entrySet())
            j.put(e.getKey(),transformar(e.getValue()));
        return j;
    }
    private static Object transformar(Object valor) throws Exception {
        if(valor==null)return JSONObject.NULL;
        if(valor instanceof Timestamp) {
            Timestamp t=(Timestamp)valor;
            JSONObject o=new JSONObject();
            o.put("_firebase_tipo","timestamp");
            o.put("segundos",t.getSeconds());o.put("nanos",t.getNanoseconds());
            return o;
        }
        if(valor instanceof Blob) {
            JSONObject o=new JSONObject();
            o.put("_firebase_tipo","blob");
            o.put("base64",Base64.encodeToString(((Blob)valor).toBytes(),Base64.NO_WRAP));
            return o;
        }
        if(valor instanceof GeoPoint) {
            GeoPoint g=(GeoPoint)valor;
            JSONObject o=new JSONObject();
            o.put("_firebase_tipo","geopoint");
            o.put("lat",g.getLatitude());o.put("lon",g.getLongitude());
            return o;
        }
        if(valor instanceof DocumentReference) {
            JSONObject o=new JSONObject();
            o.put("_firebase_tipo","referencia");
            o.put("caminho",((DocumentReference)valor).getPath());
            return o;
        }
        if(valor instanceof Map) {
            JSONObject o=new JSONObject();
            for(Object k:((Map<?,?>)valor).keySet())
                o.put(String.valueOf(k),transformar(((Map<?,?>)valor).get(k)));
            return o;
        }
        if(valor instanceof List) {
            JSONArray a=new JSONArray();
            for(Object v:(List<?>)valor)a.put(transformar(v));
            return a;
        }
        if(valor instanceof Boolean || valor instanceof Number ||
                valor instanceof String) return valor;
        return String.valueOf(valor);
    }
    private static String texto(Object o){return o==null?"":String.valueOf(o).trim();}
    private static String abreviar(String s){
        if(s==null||s.isEmpty())return "(vazio)";
        return s.length()>12?s.substring(0,6)+"..."+s.substring(s.length()-4):"(presente)";
    }
    private static String mensagem(Throwable t){
        Throwable x=t;while(x.getCause()!=null&&x.getCause()!=x)x=x.getCause();
        String m=x.getMessage();
        if(m==null)return x.getClass().getSimpleName();
        if(m.toLowerCase(Locale.ROOT).contains("permission"))
            return "Firebase recusou a leitura; nenhuma escrita foi feita";
        return m.length()>150?m.substring(0,150):m;
    }
}
