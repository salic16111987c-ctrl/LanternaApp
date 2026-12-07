package com.techcell.caixadaloja;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.QueryDocumentSnapshot;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.firestore.Source;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.concurrent.TimeUnit;

/**
 * Recuperacao R66 do dispositivo MASTER original.
 *
 * Nao cria usuarios, empresas ou documentos remotos. Verifica o proprietario
 * autenticado e exige exatamente um MASTER previamente registrado no Firestore.
 * Inspecao e leitura: nenhum dado local e alterado.
 * Confirmacao: realiza backup SQLite antes de atualizar somente sync_context.
 */
public final class TechCellMasterRecovery {
    private static final String ROOT = "techcell_empresas";
    private static final String DB_NAME = "gestao_techcell.db";
    private static final long TIMEOUT = 15L;

    public static final class MasterDiferenteException extends IllegalStateException {
        public MasterDiferenteException(String texto) { super(texto); }
    }

    public static final class Diagnostico {
        public String empresaId = "";
        public String filialId = "";
        public String masterAntigoId = "";
        public String dispositivoLocalId = "";
        public String uid = "";
        public int registrosLocais;
    }

    private TechCellMasterRecovery() {}

    /** Mantem servicos de escrita suspensos ate reconciliar os dados. */
    public static boolean emSeguranca(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences("techcell_master_recovery_r66", Context.MODE_PRIVATE)
                .getBoolean("bloquear_sincronizacao", false);
    }


    public static Diagnostico consultar(Context context) throws Exception {
        Context app = context.getApplicationContext();
        FirebaseUser usuario = TechCellCloudSync.auth(app).getCurrentUser();
        if (usuario == null) throw new IllegalStateException("Entre com a conta Master no Firebase antes de recuperar.");

        GestaoDbHelper banco = new GestaoDbHelper(app);
        GestaoDbHelper.SyncContext local;
        int registros;
        try {
            local = banco.getSyncContext();
            registros = banco.countDadosLocaisParaVinculo();
        } finally { banco.close(); }

        DocumentSnapshot empresa = TechCellAccess.localizarEmpresaDoProprietario(app, usuario, local);
        if (empresa == null || !empresa.exists() ||
                !usuario.getUid().equals(texto(empresa.get("owner_uid")))) {
            throw new IllegalStateException("O Firebase nao confirmou esta conta como proprietaria da empresa.");
        }
        if (registros > 0 && !empresa.getId().equalsIgnoreCase(texto(local.empresaUuid))) {
            throw new IllegalStateException(
                "Ha cadastros ou vendas neste aparelho vinculados a outro identificador de empresa. " +
                "Nenhum dado sera alterado sem conferir um backup da base local.");
        }

        QuerySnapshot dispositivos = Tasks.await(
            empresa.getReference().collection("dispositivos").get(Source.SERVER),
            TIMEOUT, TimeUnit.SECONDS);
        String master = "";
        String filialMaster = "";
        int candidatos = 0;
        for (QueryDocumentSnapshot item : dispositivos) {
            if (!"MASTER".equalsIgnoreCase(texto(item.get("papel")))) continue;
            candidatos++;
            master = item.getId();
            filialMaster = texto(item.get("filial_uuid"));
            String registrado = texto(item.get("dispositivo_uuid"));
            if (!registrado.isEmpty() && !registrado.equalsIgnoreCase(master)) {
                throw new IllegalStateException("Cadastro do Master inconsistente na nuvem. Recuperacao bloqueada.");
            }
        }
        if (candidatos == 0) throw new IllegalStateException(
            "A empresa foi encontrada, mas nao ha Master cadastrado na nuvem. " +
            "Nao sera criado outro Master automaticamente.");
        if (candidatos != 1) throw new IllegalStateException(
            "A empresa possui mais de um Master registrado. A recuperacao automatica foi bloqueada.");

        String filialEmpresa = texto(empresa.get("filial_uuid"));
        if (!filialEmpresa.isEmpty() && !filialMaster.isEmpty() &&
                !filialEmpresa.equalsIgnoreCase(filialMaster)) {
            throw new IllegalStateException("A filial do Master e da empresa nao coincidem.");
        }
        Diagnostico d = new Diagnostico();
        d.empresaId = empresa.getId();
        d.filialId = !filialMaster.isEmpty() ? filialMaster :
                (!filialEmpresa.isEmpty() ? filialEmpresa : empresa.getId());
        d.masterAntigoId = master;
        d.dispositivoLocalId = texto(local.dispositivoUuid);
        d.uid = usuario.getUid();
        d.registrosLocais = registros;
        return d;
    }

    public static String confirmar(Context context, Diagnostico solicitado) throws Exception {
        Context app = context.getApplicationContext();
        if (solicitado == null) throw new IllegalArgumentException("Confirmação da recuperacao nao encontrada.");
        if (!TechCellSyncCoordinator.iniciarManutencao()) {
            throw new IllegalStateException("Sincronizacao em andamento. Nenhum dado foi alterado.");
        }
        try {
            TechCellBackgroundSync.parar(app);
            // Consultar outra vez APOS a confirmacao. Sem confiar em dados antigos
            // mantidos na tela.
            Diagnostico atual = consultar(app);
            if (!atual.empresaId.equals(solicitado.empresaId) ||
                !atual.masterAntigoId.equals(solicitado.masterAntigoId) ||
                !atual.dispositivoLocalId.equals(solicitado.dispositivoLocalId) ||
                !atual.uid.equals(solicitado.uid) ||
                atual.registrosLocais != solicitado.registrosLocais) {
                throw new IllegalStateException("O vinculo mudou antes da confirmacao. Recuperacao cancelada.");
            }

            // Backup do banco completo, incluindo vendas, antes de alterar sync_context.
            File backup = fazerBackupInterno(app);

            // Falhar fechado: mesmo se ocorrer interrupcao antes de concluir o
            // vinculo, o app nao podera enviar um banco incompleto a nuvem.
            boolean salvo = app.getSharedPreferences("techcell_master_recovery_r66", Context.MODE_PRIVATE)
                    .edit().putBoolean("bloquear_sincronizacao", true)
                    .putString("backup", backup.getAbsolutePath())
                    .commit();
            if (!salvo) throw new IllegalStateException(
                    "Nao foi possivel registrar protecao de sincronizacao. Nenhuma configuracao foi alterada.");

            GestaoDbHelper helper = new GestaoDbHelper(app);
            try {
                SQLiteDatabase sql = helper.getWritableDatabase();
                sql.beginTransaction();
                try {
                    GestaoDbHelper.SyncContext c = helper.getSyncContext();
                    if (!atual.dispositivoLocalId.equals(texto(c.dispositivoUuid)) ||
                            helper.countDadosLocaisParaVinculo() != atual.registrosLocais) {
                        throw new IllegalStateException("O banco mudou depois do backup. Recuperacao cancelada.");
                    }
                    ContentValues v = new ContentValues();
                    v.put("empresa_uuid", atual.empresaId);
                    v.put("filial_uuid", atual.filialId);
                    v.put("dispositivo_uuid", atual.masterAntigoId);
                    v.put("papel_dispositivo", "MASTER");
                    v.put("nome_dispositivo", "Master da loja");
                    v.put("master_tipo", "ANDROID");
                    v.put("master_host", "");
                    v.put("master_device_uuid", "");
                    v.put("master_name", "");
                    v.put("master_auth_token", "");
                    v.put("configurado", 1);
                    v.put("cloud_ativa", 1);
                    v.put("updated_at", System.currentTimeMillis());
                    if (sql.update("sync_context", v, "id=1", null) != 1)
                        throw new IllegalStateException("Falha ao restaurar identificacao local.");
                    sql.setTransactionSuccessful();
                } finally { sql.endTransaction(); }
            } finally { helper.close(); }
            return backup.getAbsolutePath();
        } finally { TechCellSyncCoordinator.finalizarManutencao(); }
    }

    private static File fazerBackupInterno(Context app) throws Exception {
        File pasta = new File(app.getFilesDir(), "techcell_master_recovery");
        if (!pasta.exists() && !pasta.mkdirs()) throw new IllegalStateException("Nao foi possivel criar pasta de backup.");

        GestaoDbHelper helper = new GestaoDbHelper(app);
        try {
            SQLiteDatabase sql = helper.getWritableDatabase();
            try (Cursor c = sql.rawQuery("PRAGMA wal_checkpoint(FULL)", null)) {
                if (c.moveToFirst() && c.getInt(0) != 0) {
                    throw new IllegalStateException("Banco ocupado: backup interrompido sem alterar dados.");
                }
            }
        } finally { helper.close(); }

        File origem = app.getDatabasePath(DB_NAME);
        if (!origem.isFile() || origem.length() < 100)
            throw new IllegalStateException("Banco original indisponivel. Recuperacao nao executada.");
        File destino = new File(pasta, "antes_master_" + System.currentTimeMillis() + ".db");
        try (FileInputStream in = new FileInputStream(origem);
             FileOutputStream out = new FileOutputStream(destino)) {
            byte[] buffer = new byte[65536]; int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            out.getFD().sync();
        }
        if (destino.length() != origem.length()) {
            destino.delete();
            throw new IllegalStateException("Copia do banco incompleta. Recuperacao cancelada.");
        }
        SQLiteDatabase verificado = SQLiteDatabase.openDatabase(
                destino.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
        try (Cursor c = verificado.rawQuery("PRAGMA integrity_check", null)) {
            if (!c.moveToFirst() || !"ok".equalsIgnoreCase(c.getString(0))) {
                throw new IllegalStateException("Backup inconsistente. Recuperacao cancelada.");
            }
        } finally { verificado.close(); }
        return destino;
    }

    private static String texto(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }
}
