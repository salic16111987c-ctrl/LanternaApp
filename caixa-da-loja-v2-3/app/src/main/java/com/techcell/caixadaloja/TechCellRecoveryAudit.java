package com.techcell.caixadaloja;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.AggregateSource;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.Source;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * R67 - auditoria somente de leitura. NAO modifica SQLite, sincroniza, publica
 * ou apaga dados. Contagens sao indicadores, nao prova de igualdade de registros.
 */
public final class TechCellRecoveryAudit {
    private static final long TIMEOUT_SECONDS = 20L;
    private TechCellRecoveryAudit() {}

    public static String conferir(Context context) {
        Context app = context.getApplicationContext();
        StringBuilder sb = new StringBuilder();
        sb.append("TECH CELL ACS - Auditoria de recuperacao R67\n");
        sb.append(new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", new Locale("pt","BR"))
                .format(new Date())).append("\n");
        sb.append("MODO: SOMENTE LEITURA - NAO LIBERA OPERACAO\n\n");

        if (!TechCellMasterRecovery.emSeguranca(app)) {
            return "Auditoria indisponivel: o aparelho nao esta em modo de recuperacao protegida.";
        }
        FirebaseUser usuario = TechCellCloudSync.auth(app).getCurrentUser();
        if (usuario == null || !TechCellAccess.temSessaoValida(app)) {
            return "Acesso bloqueado: conta Master autenticada e sessao validada sao obrigatorias.";
        }

        String empresaId = "";
        GestaoDbHelper db = new GestaoDbHelper(app);
        try {
            GestaoDbHelper.SyncContext ctx = db.getSyncContext();
            empresaId = ctx.empresaUuid == null ? "" : ctx.empresaUuid.trim();
            sb.append("Papel local: ").append(ctx.papelDispositivo).append("\n");
            sb.append("Empresa: ").append(ocultar(empresaId)).append("\n");
            sb.append("Master local: ").append(ocultar(ctx.dispositivoUuid)).append("\n");
            sb.append("Firebase autenticado: SIM\n");
            sb.append("Protecao de escrita: ATIVA\n\n");

            SQLiteDatabase sql = db.getReadableDatabase();
            sb.append("BANCO LOCAL (SQLite)\n");
            String[] tabelas = {"produtos","clientes","fornecedores","despesas","vendas","venda_itens"};
            for (String tabela : tabelas) {
                try (Cursor c = sql.rawQuery("SELECT COUNT(*) FROM " + tabela, null)) {
                    sb.append(tabela).append(": ").append(c.moveToFirst() ? c.getLong(0) : "falha").append("\n");
                } catch (Exception e) {
                    sb.append(tabela).append(": ERRO de leitura\n");
                }
            }
            try(Cursor check = sql.rawQuery("PRAGMA quick_check",null)) {
                sb.append("Verificacao SQLite: ")
                    .append(check.moveToFirst()?check.getString(0):"SEM RESULTADO").append("\n");
            } catch (Exception e) {
                sb.append("Verificacao SQLite: ERRO\n");
            }
        } finally { db.close(); }

        String backup = app.getSharedPreferences("techcell_master_recovery_r66", Context.MODE_PRIVATE)
                .getString("backup","");
        File arquivo = backup.isEmpty() ? null : new File(backup);
        sb.append("Backup interno antes da recuperacao: ")
          .append(arquivo != null && arquivo.isFile() && arquivo.length()>100 ? "PRESENTE" : "NAO VERIFICADO")
          .append("\n\n");

        if (empresaId.isEmpty()) {
            sb.append("FIREBASE: identificador de empresa nao encontrado.\n");
            return sb.toString();
        }

        sb.append("FIREBASE FIRESTORE (somente leitura)\n");
        DocumentReference empresa = TechCellCloudSync.firestore(app)
                .collection("techcell_empresas").document(empresaId);
        try {
            DocumentSnapshot doc = Tasks.await(empresa.get(Source.SERVER),TIMEOUT_SECONDS,TimeUnit.SECONDS);
            if(!doc.exists()) {
                sb.append("Empresa: NAO ENCONTRADA\n");
                return sb.toString();
            }
            if(!usuario.getUid().equals(texto(doc.get("owner_uid")))) {
                sb.append("ALERTA: conta atual nao e proprietaria desta empresa.\n");
                return sb.toString();
            }
            sb.append("Empresa: encontrada e proprietario confirmado\n");
        } catch(Exception e) {
            sb.append("Falha de leitura da empresa: ").append(limparErro(e)).append("\n");
            return sb.toString();
        }
        String[] colecoes = {"produtos","clientes","fornecedores","despesas","vendas","usuarios",
            "caixa_movimentos","caixa_fechamentos"};
        for(String colecao : colecoes) {
            try {
                long count = Tasks.await(empresa.collection(colecao).count()
                        .get(AggregateSource.SERVER), TIMEOUT_SECONDS,TimeUnit.SECONDS).getCount();
                sb.append(colecao).append(": ").append(count).append("\n");
            } catch(Exception e) {
                sb.append(colecao).append(": SEM CONSULTA (")
                  .append(limparErro(e)).append(")\n");
            }
        }
        sb.append("\nATENCAO: totais locais e na nuvem nao sao equivalentes em todos os modulos.\n");
        sb.append("Esta comparacao NAO confirma integridade de cada venda, saldo ou estoque.\n");
        sb.append("Nao liberar sincronizacao ou vendas apenas por este relatorio.\n");
        return sb.toString();
    }

    private static String ocultar(String id) {
        if(id == null || id.isEmpty()) return "(vazio)";
        return id.length() < 13 ? "(identificador presente)" :
            id.substring(0,6) + "..." + id.substring(id.length()-4);
    }

    private static String texto(Object obj) {
        return obj == null ? "" : String.valueOf(obj).trim();
    }

    private static String limparErro(Throwable e) {
        Throwable x=e;
        while(x.getCause()!=null && x.getCause()!=x) x=x.getCause();
        String m = x.getMessage();
        if(m==null||m.trim().isEmpty()) return x.getClass().getSimpleName();
        if(m.toLowerCase(Locale.ROOT).contains("permission")) return "permissao negada";
        if(m.length()>140) return m.substring(0,140);
        return m.replace('\n',' ').replace('\r',' ');
    }
}
