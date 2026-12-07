package com.techcell.caixadaloja;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Base64;

import com.google.firebase.auth.FirebaseUser;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * R70 - simulacao LOCAL de reconstrucao do banco do Master.
 *
 * Fontes: arquivo isolado criado pela R68/R69 e estrutura do SQLite comercial.
 * DESTINO: APENAS uma COPIA PRIVADA em outro arquivo. NAO toca em dados
 * comerciais nem realiza quaisquer consultas/leitura/escrita no Firebase.
 * Nao concede acesso a vendas e nunca retira o modo protegido.
 */
public final class TechCellOfflinePreviewR70 {
    private static final String PREF = "techcell_preview_recovery_r70";
    private static final String DB_NAME = "gestao_techcell.db";
    private static final String ARCHIVE = "firebase_archive_r68.sqlite";
    private static final String[] COLECOES = {
        "produtos","clientes","fornecedores","despesas","vendas"
    };
    private static final String[] TABELAS_PREVIEW = {
        "produtos","clientes","fornecedores","despesas","vendas","venda_itens"
    };
    private static volatile boolean executando;
    private TechCellOfflinePreviewR70() {}

    public interface Progresso {
        void informar(String estado);
    }

    public static boolean estaExecutando() {return executando;}

    public static synchronized String montar(Context context, Progresso progresso) throws Exception {
        if(executando) throw new IllegalStateException("A pre-visualizacao ja esta em andamento.");
        executando=true;
        try{return executar(context.getApplicationContext(),progresso);}
        finally{executando=false;}
    }

    private static String executar(Context app, Progresso progresso) throws Exception {
        if(!TechCellMasterRecovery.emSeguranca(app))
            throw new IllegalStateException("O Master precisa continuar em recuperacao protegida.");
        if(!TechCellAccess.podeAdministrar(app))
            throw new IllegalStateException("Acesso Master valido e necessario.");
        FirebaseUser owner = TechCellCloudSync.auth(app).getCurrentUser();
        if(owner==null || !owner.getUid().equals(TechCellAccess.sessao(app).uid))
            throw new IllegalStateException("Conta proprietaria nao coincide com sessao.");
        if(!TechCellFirebaseArchiveR68.arquivoCompleto(app))
            throw new IllegalStateException("Arquivo do Firebase incompleto. Finalize primeiro a copia R69.");

        if(!TechCellSyncCoordinator.iniciarManutencao())
            throw new IllegalStateException("Banco ocupado. Nenhum dado alterado.");
        File preview=null;
        try {
            TechCellBackgroundSync.parar(app);
            File pasta=new File(app.getFilesDir(),"techcell_master_recovery");
            File arquivo=new File(pasta,ARCHIVE);
            if(!arquivo.isFile() || arquivo.length()<1024)
                throw new IllegalStateException("Copia de origem do Firebase nao encontrada.");

            GestaoDbHelper helper=new GestaoDbHelper(app);
            GestaoDbHelper.SyncContext contexto;
            try {
                contexto=helper.getSyncContext();
                for(String tabela:TABELAS_PREVIEW) {
                    long quantidade=total(helper.getReadableDatabase(),tabela);
                    if(quantidade>0) throw new IllegalStateException(
                        "Banco comercial deixou de estar vazio ("+tabela+"). " +
                        "Reconstrucao automatica bloqueada para nao substituir dados reais.");
                }
            } finally {helper.close();}

            File comercial=app.getDatabasePath(DB_NAME);
            if(!comercial.isFile())
                throw new IllegalStateException("Banco comercial nao encontrado. Nenhuma alteracao feita.");

            preview=new File(pasta,"simulacao_master_r70_"+System.currentTimeMillis()+".sqlite");
            if(preview.exists()) throw new IllegalStateException("Arquivo da simulacao ja existe.");
            // Banco de destino privado e separado; o comercial nao e aberto
            // para escrita. O WAL do comercial ja existe no aplicativo e nao
            // pode ser descartado. Executamos checkpoint antes de copiar.
            GestaoDbHelper checkpoint=new GestaoDbHelper(app);
            try {
                SQLiteDatabase original=checkpoint.getWritableDatabase();
                try(Cursor c=original.rawQuery("PRAGMA wal_checkpoint(FULL)",null)){
                    if(c.moveToFirst() && c.getInt(0)!=0)
                        throw new IllegalStateException("Banco ocupado; simulação não iniciada.");
                }
            } finally {checkpoint.close();}
            copiar(comercial,preview);
            informar(progresso,"Simulacao isolada criada. Reconstruindo os cadastros...");

            SQLiteDatabase fonte=SQLiteDatabase.openDatabase(
                arquivo.getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY);
            SQLiteDatabase destino=null;
            Relatorio r=new Relatorio();
            try {
                destino=SQLiteDatabase.openDatabase(
                    preview.getAbsolutePath(),null,SQLiteDatabase.OPEN_READWRITE);
                for(String colecao:COLECOES) {
                    restaurarColecao(fonte,destino,colecao,contexto,r,progresso);
                }
                restaurarEmpresa(fonte,destino,contexto);
                conferir(fonte,destino,r);
                validarIntegridade(destino);
                informar(progresso,"Simulacao concluida. O banco comercial segue intacto.");
            } finally {
                if(destino!=null)destino.close();
                fonte.close();
            }

            app.getSharedPreferences(PREF,Context.MODE_PRIVATE).edit()
                .putString("arquivo",preview.getAbsolutePath())
                .putString("empresa_uuid",contexto.empresaUuid)
                .putString("uid",owner.getUid())
                .putLong("validado_em",System.currentTimeMillis())
                .putLong("vendas_sem_itens",r.semItens)
                .putLong("itens_sem_produto",r.itensSemProduto)
                .putLong("itens",r.itens)
                .commit();

            return relatorio(app);
        } catch(Throwable e) {
            if(preview!=null) {
                preview.delete();
                new File(preview.getAbsolutePath()+"-wal").delete();
                new File(preview.getAbsolutePath()+"-shm").delete();
            }
            if(e instanceof Exception)throw (Exception)e;
            throw new IllegalStateException(e);
        } finally {TechCellSyncCoordinator.finalizarManutencao();}
    }

    private static void copiar(File origem,File destino) throws Exception {
        try(FileInputStream in=new FileInputStream(origem);
            FileOutputStream out=new FileOutputStream(destino)) {
            byte[] buf=new byte[65536];int n;
            while((n=in.read(buf))!=-1)out.write(buf,0,n);
            out.getFD().sync();
        }
        if(origem.length()!=destino.length())
            throw new IllegalStateException("Copia inicial incompleta.");
    }

    private static final class Relatorio {
        long semItens;
        long itensSemProduto;
        long itens;
        BigDecimal valorFonte=BigDecimal.ZERO;
    }

    private static void restaurarColecao(SQLiteDatabase fonte,SQLiteDatabase destino,
                                          String tabela,GestaoDbHelper.SyncContext ctx,
                                          Relatorio r,Progresso progresso) throws Exception {
        Set<String> colunas=colunas(destino,tabela);
        Set<String> obrigatorios=obrigatorios(destino,tabela);
        Set<String> colItem="vendas".equals(tabela)?colunas(destino,"venda_itens"):null;
        Set<String> obrigatoriosItem="vendas".equals(tabela)?obrigatorios(destino,"venda_itens"):null;
        long n=0;
        destino.beginTransaction();
        try(Cursor c=fonte.rawQuery(
                "SELECT documento,json FROM archive_docs WHERE colecao=? ORDER BY documento",
                new String[]{tabela})) {
            while(c.moveToNext()) {
                String uuid=c.getString(0);
                JSONObject dados=new JSONObject(c.getString(1));
                ContentValues values=converter(dados,colunas);
                values.remove("id");
                if(colunas.contains("uuid"))values.put("uuid",uuid);
                if(colunas.contains("empresa_uuid"))values.put("empresa_uuid",ctx.empresaUuid);
                if(colunas.contains("filial_uuid"))values.put("filial_uuid",ctx.filialUuid);
                if(colunas.contains("sync_status"))values.put("sync_status","CLOUD_SYNCED");
                if(colunas.contains("sync_updated_at"))
                    values.put("sync_updated_at",System.currentTimeMillis());
                validarObrigatorios(obrigatorios,tabela,values,uuid);
                long id=destino.insertOrThrow(tabela,null,values);

                if("vendas".equals(tabela)) {
                    Object total=dados.opt("total");
                    if(!(total instanceof Number))
                        throw new IllegalStateException("Venda sem total numerico, identificador "+resumo(uuid));
                    r.valorFonte=r.valorFonte.add(new BigDecimal(total.toString()));
                    JSONArray itens=dados.optJSONArray("itens");
                    if(itens==null || itens.length()==0)r.semItens++;
                    if(itens!=null)for(int i=0;i<itens.length();i++) {
                        JSONObject item=itens.optJSONObject(i);
                        if(item==null)throw new IllegalStateException(
                            "Item de venda invalido, identificador "+resumo(uuid));
                        ContentValues v=converter(item,colItem);
                        v.remove("id");
                        v.put("venda_id",id);
                        String codigo=item.optString("codigo","");
                        long produto=produtoPorCodigo(destino,codigo);
                        if(produto<=0)r.itensSemProduto++;
                        v.put("produto_id",produto);
                        if(colItem.contains("empresa_uuid"))v.put("empresa_uuid",ctx.empresaUuid);
                        if(colItem.contains("filial_uuid"))v.put("filial_uuid",ctx.filialUuid);
                        if(colItem.contains("sync_status"))v.put("sync_status","CLOUD_SYNCED");
                        if(colItem.contains("sync_updated_at"))
                            v.put("sync_updated_at",System.currentTimeMillis());
                        validarObrigatorios(obrigatoriosItem,"venda_itens",v,uuid);
                        destino.insertOrThrow("venda_itens",null,v);
                        r.itens++;
                    }
                }
                n++;
                if(n%250==0)informar(progresso,"Reconstruindo "+tabela+": "+n+" registros");
            }
            destino.setTransactionSuccessful();
        } finally {destino.endTransaction();}
    }

    private static void restaurarEmpresa(SQLiteDatabase fonte,SQLiteDatabase destino,
                                          GestaoDbHelper.SyncContext ctx) throws Exception {
        try(Cursor c=fonte.rawQuery(
                "SELECT json FROM archive_docs WHERE colecao='_empresa' LIMIT 1",null)) {
            if(!c.moveToFirst())throw new IllegalStateException("Configuracao da empresa ausente.");
            JSONObject doc=new JSONObject(c.getString(0));
            JSONObject config=doc.optJSONObject("config");
            if(config==null)return;
            Set<String> colunas=colunas(destino,"empresa_config");
            ContentValues v=converter(config,colunas);
            v.put("id",1);
            if(colunas.contains("empresa_uuid"))v.put("empresa_uuid",ctx.empresaUuid);
            if(colunas.contains("filial_uuid"))v.put("filial_uuid",ctx.filialUuid);
            if(colunas.contains("sync_status"))v.put("sync_status","CLOUD_SYNCED");
            destino.insertWithOnConflict("empresa_config",null,v,SQLiteDatabase.CONFLICT_REPLACE);
        }
    }

    private static void conferir(SQLiteDatabase fonte,SQLiteDatabase destino,Relatorio r) {
        for(String tabela:COLECOES) {
            long esperado=totalArquivo(fonte,tabela);
            long recebido=total(destino,tabela);
            if(esperado!=recebido)throw new IllegalStateException(
                "Divergencia na simulacao de "+tabela+": arquivo "+esperado+
                " versus SQLite "+recebido);
        }
        long itemCount=total(destino,"venda_itens");
        if(itemCount!=r.itens)
            throw new IllegalStateException("Divergencia de itens da venda na simulacao.");
        BigDecimal somado;
        try(Cursor c=destino.rawQuery("SELECT COALESCE(SUM(total),0) FROM vendas",null)){
            if(!c.moveToFirst())throw new IllegalStateException("Falha calculando total vendas.");
            somado=new BigDecimal(c.getString(0));
        }
        if(r.valorFonte.subtract(somado).abs().compareTo(new BigDecimal("0.05"))>0)
            throw new IllegalStateException("Total financeiro diverge do arquivo de origem.");
    }

    private static void validarIntegridade(SQLiteDatabase destino) {
        try(Cursor c=destino.rawQuery("PRAGMA integrity_check",null)) {
            if(!c.moveToFirst() || !"ok".equalsIgnoreCase(c.getString(0)))
                throw new IllegalStateException("A simulacao nao passou em integrity_check.");
        }
    }

    private static Set<String> obrigatorios(SQLiteDatabase db,String tabela) {
        Set<String> out=new HashSet<>();
        try(Cursor c=db.rawQuery("PRAGMA table_info("+tabela+")",null)){
            while(c.moveToNext()){
                String nome=c.getString(c.getColumnIndexOrThrow("name"));
                int notNull=c.getInt(c.getColumnIndexOrThrow("notnull"));
                int defaultIdx=c.getColumnIndexOrThrow("dflt_value");
                if(!"id".equals(nome) && notNull==1 && c.isNull(defaultIdx))
                    out.add(nome);
            }
        }
        return out;
    }

    private static void validarObrigatorios(Set<String> campos,String tabela,ContentValues v,
                                             String uuid) {
        for(String nome:campos){
            if(!v.containsKey(nome) || v.get(nome)==null)
                throw new IllegalStateException(
                    "Campo obrigatorio ausente em "+tabela+" ("+nome+
                    "); registro "+resumo(uuid)+". Arquivo original preservado.");
        }
    }

    private static ContentValues converter(JSONObject json,Set<String> colunas) throws Exception {
        ContentValues v=new ContentValues();
        JSONArray names=json.names();
        if(names==null)return v;
        for(int i=0;i<names.length();i++){
            String nome=names.getString(i);
            if(!colunas.contains(nome)||"id".equals(nome)||"venda_id".equals(nome)||
               "produto_id".equals(nome))continue;
            Object o=json.opt(nome);
            if(o==null||o==JSONObject.NULL){v.putNull(nome);continue;}
            if(o instanceof JSONObject) {
                JSONObject objeto=(JSONObject)o;
                String tipo=objeto.optString("__techcell_tipo","");
                if("timestamp".equals(tipo)) {
                    long ms=objeto.optLong("segundos",0)*1000L+
                            objeto.optLong("nanos",0)/1000000L;
                    v.put(nome,ms);
                }else if("date".equals(tipo))v.put(nome,objeto.optLong("millis",0));
                else if("blob".equals(tipo))
                    v.put(nome,Base64.decode(objeto.optString("base64",""),Base64.DEFAULT));
                else throw new IllegalStateException("Campo de objeto nao mapeado: "+nome);
            }else if(o instanceof JSONArray) {
                throw new IllegalStateException("Lista inesperada no campo "+nome);
            }else if(o instanceof Boolean)v.put(nome,(Boolean)o?1:0);
            else if(o instanceof Double || o instanceof Float)v.put(nome,((Number)o).doubleValue());
            else if(o instanceof Number)v.put(nome,((Number)o).longValue());
            else v.put(nome,String.valueOf(o));
        }
        return v;
    }

    private static Set<String> colunas(SQLiteDatabase db,String nome) {
        Set<String> set=new HashSet<>();
        try(Cursor c=db.rawQuery("PRAGMA table_info("+nome+")",null)){
            while(c.moveToNext())set.add(c.getString(c.getColumnIndexOrThrow("name")));
        }
        return set;
    }

    private static long produtoPorCodigo(SQLiteDatabase db,String codigo) {
        if(codigo==null || codigo.trim().isEmpty())return 0;
        try(Cursor c=db.rawQuery(
                "SELECT id FROM produtos WHERE codigo=? LIMIT 1",
                new String[]{codigo.trim()})){
            return c.moveToFirst()?c.getLong(0):0;
        }
    }

    private static long totalArquivo(SQLiteDatabase db,String tabela) {
        try(Cursor c=db.rawQuery("SELECT COUNT(*) FROM archive_docs WHERE colecao=?",
                new String[]{tabela})){
            return c.moveToFirst()?c.getLong(0):0;
        }
    }

    private static long total(SQLiteDatabase db,String tabela) {
        try(Cursor c=db.rawQuery("SELECT COUNT(*) FROM "+tabela,null)){
            return c.moveToFirst()?c.getLong(0):0;
        }
    }

    public static String relatorio(Context context) {
        Context app=context.getApplicationContext();
        if(!TechCellMasterRecovery.emSeguranca(app))
            return "Simulacao disponivel apenas em recuperacao protegida.";
        SharedPreferences p=app.getSharedPreferences(PREF,Context.MODE_PRIVATE);
        String caminho=p.getString("arquivo","");
        if(caminho.isEmpty())return "Nenhuma simulacao local foi concluida.";
        File preview=new File(caminho);
        if(!preview.isFile())return "Arquivo da simulacao nao encontrado.";
        GestaoDbHelper h=new GestaoDbHelper(app);
        GestaoDbHelper.SyncContext ctx;
        try{ctx=h.getSyncContext();}finally{h.close();}
        FirebaseUser user=TechCellCloudSync.auth(app).getCurrentUser();
        if(user==null||!ctx.empresaUuid.equals(p.getString("empresa_uuid",""))||
            !user.getUid().equals(p.getString("uid","")))
            return "A simulacao pertence a outra empresa/usuario. Acesso negado.";
        SQLiteDatabase db=null;
        try {
            db=SQLiteDatabase.openDatabase(preview.getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY);
            StringBuilder b=new StringBuilder();
            b.append("SIMULACAO LOCAL R70 - NAO LIBERADA PARA VENDAS\n");
            b.append("Fonte: copia Firebase R68/R69; destino: SQLite separado\n");
            for(String tabela:TABELAS_PREVIEW)
                b.append(tabela).append(": ").append(total(db,tabela)).append("\n");
            b.append("Vendas sem itens no arquivo: ").append(p.getLong("vendas_sem_itens",0)).append("\n");
            b.append("Itens sem vinculo com produto: ").append(p.getLong("itens_sem_produto",0)).append("\n");
            b.append("Banco comercial ORIGINAL intacto.\n");
            b.append("Firebase sem qualquer gravacao.\n");
            b.append("Master permanece em modo protegido; esta simulacao NAO libera operacao.\n");
            return b.toString();
        }catch(Exception e){return "Falha consultando simulacao: "+e.getMessage();}
        finally{if(db!=null)db.close();}
    }

    private static String resumo(String id){
        if(id==null || id.length()<=8)return "(identificador preservado)";
        return id.substring(0,4)+"..."+id.substring(id.length()-4);
    }

    private static void informar(Progresso p,String text){if(p!=null)p.informar(text);}
}
