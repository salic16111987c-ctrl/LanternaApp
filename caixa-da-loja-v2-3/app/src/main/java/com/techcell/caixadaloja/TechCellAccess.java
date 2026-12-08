package com.techcell.caixadaloja;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.sqlite.SQLiteDatabase;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.firestore.Source;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Sessão local + permissões granulares + licença comercial da empresa. */
public final class TechCellAccess {
    private static final String ROOT = "techcell_empresas";
    private static final String PREF = "techcell_access_v1";
    private static final long READ_TIMEOUT_SECONDS = 12L;

    public enum Perfil { MASTER, GERENTE, CAIXA, NENHUM }

    public static class Sessao {
        public boolean valida;
        public boolean ativo;
        public boolean proprietario;
        public String uid = "";
        public String nome = "";
        public String email = "";
        public String empresaUuid = "";
        public Perfil perfil = Perfil.NENHUM;
        public Set<String> permissoes = new LinkedHashSet<>();
    }

    private TechCellAccess() {}

    public static boolean controleAtivo(Context context) {
        // R63 RECUPERACAO: a autenticacao e obrigatoria mesmo quando a opcao
        // de sincronizacao Firebase foi desativada no banco local.
        // NUNCA confundir "nuvem desativada" com "acesso Master autorizado".
        return true;
    }

    public static Sessao sessao(Context context) {
        Context app = context.getApplicationContext();
        if (TechCellDeveloperTestMode.ativo(app) && TechCellDeveloperAccess.ehDesenvolvedor(app)) {
            return TechCellDeveloperTestMode.sessaoSimulada(app);
        }

        Sessao s = new Sessao();
        GestaoDbHelper db = new GestaoDbHelper(app);
        GestaoDbHelper.SyncContext ctx;
        try { ctx = db.getSyncContext(); }
        finally { db.close(); }

        // R71: perfis exclusivamente simulados no pacote de laboratório.
        if ("com.techcell.techcellacs.integracao.lab".equals(app.getPackageName())) {
            s.valida = true; s.ativo = true;
            s.perfil = !ctx.configurado || "MASTER".equalsIgnoreCase(ctx.papelDispositivo) ? Perfil.MASTER : Perfil.CAIXA;
            s.nome = "USUÁRIO FICTÍCIO"; s.uid = "lab-r71";
            s.empresaUuid = ctx.empresaUuid;
            s.proprietario = s.perfil == Perfil.MASTER;
            s.permissoes = TechCellPermissions.padrao(s.perfil.name());
            return s;
        }
        // R63: sem login Firebase e sem permissao previamente validada,
        // nenhuma sessao pode ser considerada Master, mesmo offline.
        // O cache autenticado continua disponivel para uso offline depois do login.

        FirebaseUser atual;
        try { atual = TechCellCloudSync.auth(app).getCurrentUser(); }
        catch (Throwable e) { atual = null; }
        if (atual == null) return s;

        SharedPreferences p = prefs(app);
        String uid = p.getString("uid", "");
        String empresa = p.getString("empresa_uuid", "");
        String empresaAtual = ctx.empresaUuid == null ? "" : ctx.empresaUuid;
        if (!atual.getUid().equals(uid) || !empresaAtual.equals(empresa)) return s;

        s.uid = uid;
        s.empresaUuid = empresa;
        s.nome = p.getString("nome", "");
        s.email = p.getString("email", atual.getEmail() == null ? "" : atual.getEmail());
        s.ativo = p.getBoolean("ativo", false);
        s.proprietario = p.getBoolean("proprietario", false);
        s.perfil = normalizar(p.getString("perfil", ""));
        String csv = p.getString("permissoes_csv", "");
        if (csv == null || csv.trim().isEmpty()) {
            s.permissoes = TechCellPermissions.padrao(s.perfil.name());
        } else {
            LinkedHashSet<String> ps = new LinkedHashSet<>();
            for (String x : csv.split(",")) if (!x.trim().isEmpty()) ps.add(x.trim().toUpperCase(Locale.ROOT));
            s.permissoes = ps;
        }
        s.valida = s.ativo && s.perfil != Perfil.NENHUM
                && TechCellLicenseManager.permiteSessaoLocal(app, empresaAtual, s.proprietario);
        return s;
    }

    public static boolean temSessaoValida(Context context) { return sessao(context).valida; }
    public static Perfil perfilAtual(Context context) { return sessao(context).perfil; }

    public static Sessao atualizarDaNuvem(Context context) throws Exception {
        Context app = context.getApplicationContext();
        if (TechCellDeveloperTestMode.ativo(app) && TechCellDeveloperAccess.ehDesenvolvedor(app)) {
            return TechCellDeveloperTestMode.sessaoSimulada(app);
        }

        FirebaseUser user = TechCellCloudSync.auth(app).getCurrentUser();
        if (user == null) throw new IllegalStateException("Entre com seu e-mail e senha.");

        // Atualiza primeiro o papel global. A mesma conta pode ser Desenvolvedor e Master da própria loja.
        try { TechCellDeveloperAccess.atualizar(app); } catch (Throwable ignored) {}

        GestaoDbHelper db = new GestaoDbHelper(app);
        GestaoDbHelper.SyncContext ctx;
        try {
            ctx = db.getSyncContext();

            if (!ctx.configurado || ctx.empresaUuid == null || ctx.empresaUuid.trim().isEmpty()) {
                // R64: primeiro recuperar o Master original, somente se o Firebase
                // confirmar o proprietario E o MESMO UUID deste dispositivo como MASTER.
                boolean configurou = recuperarMasterOriginalVerificado(app, user, db, ctx);
                if (!configurou) {
                    // Uma loja com dados locais nao deve ser associada automaticamente
                    // a outra empresa nem tratada como novo Caixa.
                    if (db.countDadosLocaisParaVinculo() > 0) {
                        throw new IllegalStateException(
                            "O aparelho possui vendas ou cadastros locais sem vínculo reconhecido. " +
                            "Não vamos alterar a empresa nem importar dados. Faça backup e recupere o vínculo do Master.");
                    }
                    Throwable erroIndice = null;
                    try { configurou = TechCellCloudFirstLogin.configurarSePossivel(app, user, db); }
                    catch (Throwable e) { erroIndice = e; }
                    if (!configurou) {
                        if (descobrirEmpresaProprietario(app, user, db)) configurou = true;
                    }
                    if (!configurou && erroIndice != null) {
                        String m = TechCellCloudSync.mensagemCloud(erroIndice);
                        throw new IllegalStateException("Não foi possível localizar a empresa desta conta. " +
                            (m == null ? "" : m), erroIndice);
                    }
                }
                if (configurou) ctx = db.getSyncContext();
            }

            if (!ctx.configurado) throw new IllegalStateException("Esta conta ainda não possui um vínculo de empresa disponível na nuvem.");
            if (ctx.empresaUuid == null || ctx.empresaUuid.trim().isEmpty()) throw new IllegalStateException("Este aparelho ainda não possui uma empresa vinculada.");

            String papelAparelho = ctx.papelDispositivo == null ? "" : ctx.papelDispositivo.trim();
            boolean remotoNuvem = "ADMIN".equalsIgnoreCase(papelAparelho)
                    || "CONSULTA".equalsIgnoreCase(papelAparelho)
                    || TechCellCloudFirstLogin.aceitaSemPareamento(ctx);
            if (!"MASTER".equalsIgnoreCase(papelAparelho) && !remotoNuvem) {
                String masterId = ctx.masterDeviceUuid == null ? "" : ctx.masterDeviceUuid.trim();
                if (masterId.isEmpty()) throw new IllegalStateException("Este aparelho ainda não está vinculado ao Master. Faça o pareamento inicial ou entre pela nuvem.");
            }

            DocumentReference empresa = TechCellCloudSync.firestore(app).collection(ROOT).document(ctx.empresaUuid);
            DocumentSnapshot emp = Tasks.await(empresa.get(Source.SERVER), READ_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!emp.exists()) throw new IllegalStateException("Esta empresa ainda não foi registrada na Nuvem Tech Cell.");

            String owner = texto(emp.get("owner_uid"));
            boolean ehOwner = user.getUid().equals(owner);

            TechCellLicenseManager.validarAcesso(app, ctx.empresaUuid, ehOwner);

            Sessao s = new Sessao();
            s.uid = user.getUid();
            s.email = user.getEmail() == null ? "" : user.getEmail();
            s.empresaUuid = ctx.empresaUuid;
            s.proprietario = ehOwner;

            if (ehOwner) {
                s.perfil = Perfil.MASTER;
                s.ativo = true;
                s.permissoes = TechCellPermissions.padrao("MASTER");
                DocumentSnapshot ud = null;
                try { ud = Tasks.await(empresa.collection("usuarios").document(user.getUid()).get(Source.SERVER), READ_TIMEOUT_SECONDS, TimeUnit.SECONDS); }
                catch (Throwable ignored) {}
                if (ud != null && ud.exists()) {
                    s.nome = texto(ud.get("nome"));
                    Object ativo = ud.get("ativo");
                    if (ativo instanceof Boolean) s.ativo = (Boolean) ativo;
                }
                if (s.nome.isEmpty()) s.nome = "Master";
            } else {
                DocumentSnapshot ud = Tasks.await(empresa.collection("usuarios").document(user.getUid()).get(Source.SERVER), READ_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                if (!ud.exists()) throw new IllegalStateException("Esta conta não está vinculada a esta empresa.");
                Object ativo = ud.get("ativo");
                s.ativo = !(ativo instanceof Boolean) || (Boolean) ativo;
                s.perfil = normalizar(texto(ud.get("perfil")));
                s.nome = texto(ud.get("nome"));
                s.permissoes = TechCellPermissions.ler(ud.get("permissoes"), s.perfil.name());
                if (s.nome.isEmpty()) s.nome = s.email;
            }

            if (!s.ativo) throw new IllegalStateException("Esta conta está bloqueada pelo Master.");
            if (s.perfil == Perfil.NENHUM) throw new IllegalStateException("Esta conta está sem nível de acesso válido.");

            boolean masterFisico = ehOwner && "MASTER".equalsIgnoreCase(papelAparelho);
            if (!masterFisico) {
                String device = ctx.dispositivoUuid == null ? "" : ctx.dispositivoUuid.trim();
                TechCellDeviceAuthorization.Dispositivo da = TechCellDeviceAuthorization.consultar(app, ctx.empresaUuid, device);
                if (da == null) {
                    TechCellUserCompanyIndex.Vinculo v = new TechCellUserCompanyIndex.Vinculo();
                    v.empresaUuid = ctx.empresaUuid; v.filialUuid = ctx.filialUuid; v.perfil = s.perfil.name(); v.nome = s.nome; v.proprietario = ehOwner;
                    da = TechCellDeviceAuthorization.solicitar(app, v, user);
                }
                if (da == null || TechCellDeviceAuthorization.PENDENTE.equalsIgnoreCase(da.status)) {
                    prefs(app).edit().clear().apply();
                    throw new IllegalStateException("Este aparelho está aguardando autorização do Master.");
                }
                if (TechCellDeviceAuthorization.NEGADO.equalsIgnoreCase(da.status)) {
                    encerrar(app);
                    throw new IllegalStateException("O Master negou o acesso deste aparelho.");
                }
                if (TechCellDeviceAuthorization.BLOQUEADO.equalsIgnoreCase(da.status)) {
                    encerrar(app);
                    throw new IllegalStateException("Este aparelho foi bloqueado pelo Master.");
                }
                if (!TechCellDeviceAuthorization.AUTORIZADO.equalsIgnoreCase(da.status) || !user.getUid().equals(da.uid)) {
                    encerrar(app);
                    throw new IllegalStateException("Este aparelho não possui autorização válida para esta conta.");
                }
            }

            ContentValues cloud = new ContentValues();
            cloud.put("cloud_ativa", 1);
            cloud.put("updated_at", System.currentTimeMillis());
            db.getWritableDatabase().update("sync_context", cloud, "id=1", null);

            salvar(app, s);
            s.valida = true;
            return s;
        } finally { db.close(); }
    }

    /**
     * R64: recuperacao ESTRITA do Master preexistente.
     * Sem cadastro de empresa, sem exclusao, sem importacao e sem troca de UUID.
     * Falha fechada se o Firebase nao confirmar o UUID do dispositivo como MASTER.
     */
    private static boolean recuperarMasterOriginalVerificado(
            Context app, FirebaseUser user, GestaoDbHelper db, GestaoDbHelper.SyncContext atual) throws Exception {
        // R65: uma consulta de LISTA em techcell_empresas pode ser negada pelas
        // regras atuais, mesmo que uma leitura direta da empresa seja autorizada.
        // Nao alterar regras nem tentar acesso a empresas de outros usuarios.
        DocumentSnapshot empresa = localizarEmpresaDoProprietario(app, user, atual);
        if (empresa == null) return false;
        String idDispositivo = texto(atual.dispositivoUuid);
        if (idDispositivo.isEmpty()) throw new IllegalStateException(
                "O identificador original deste celular não está disponível. Não é seguro recuperar o Master automaticamente.");

        DocumentSnapshot dispositivo = Tasks.await(
                empresa.getReference().collection("dispositivos").document(idDispositivo)
                        .get(Source.SERVER),
                READ_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (!dispositivo.exists() ||
                !"MASTER".equalsIgnoreCase(texto(dispositivo.get("papel")))) {
            throw new TechCellMasterRecovery.MasterDiferenteException(
                "A conta é proprietária, mas o identificador local não corresponde " +
                "ao Master da nuvem. A recuperação exige sua confirmação e backup prévio.");
        }

        String filialEmpresa = texto(empresa.get("filial_uuid"));
        String filialDispositivo = texto(dispositivo.get("filial_uuid"));
        if (!filialEmpresa.isEmpty() && !filialDispositivo.isEmpty() &&
                !filialEmpresa.equalsIgnoreCase(filialDispositivo)) {
            throw new IllegalStateException(
                "A filial do Master não coincide com o cadastro da empresa. Recuperação bloqueada.");
        }
        String filial = !filialDispositivo.isEmpty() ? filialDispositivo :
                (!filialEmpresa.isEmpty() ? filialEmpresa : empresa.getId());

        SQLiteDatabase banco = db.getWritableDatabase();
        banco.beginTransaction();
        try {
            ContentValues v = new ContentValues();
            v.put("empresa_uuid", empresa.getId());
            v.put("filial_uuid", filial);
            v.put("papel_dispositivo", "MASTER");
            v.put("master_tipo", "ANDROID");
            v.put("master_host", "");
            v.put("master_device_uuid", "");
            v.put("master_name", "");
            v.put("master_auth_token", "");
            v.put("configurado", 1);
            v.put("cloud_ativa", 1);
            v.put("updated_at", System.currentTimeMillis());
            if (banco.update("sync_context", v, "id=1", null) != 1) {
                throw new IllegalStateException("Não foi possível recuperar o vínculo sem alterar os dados.");
            }
            banco.setTransactionSuccessful();
        } finally { banco.endTransaction(); }
        return true;
    }

    /**
     * R65: localizar a empresa existente por leitura direta, sem enumerar empresas.
     * Ordem: UUID guardado neste celular; indice privado do UID; consulta legada.
     * Nenhum destes passos cria empresa, altera dados nem concede acesso.
     */
    static DocumentSnapshot localizarEmpresaDoProprietario(
            Context app, FirebaseUser user, GestaoDbHelper.SyncContext ctx) throws Exception {
        String uid = user.getUid();
        String idLocal = texto(ctx.empresaUuid);
        if (!idLocal.isEmpty()) {
            try {
                DocumentSnapshot doc = Tasks.await(
                        TechCellCloudSync.firestore(app).collection(ROOT)
                                .document(idLocal).get(Source.SERVER),
                        READ_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                if (doc.exists() && uid.equals(texto(doc.get("owner_uid")))) return doc;
            } catch (Exception ignored) {
                // UUID local pode estar antigo; tentar o indice privado da conta.
            }
        }

        try {
            TechCellUserCompanyIndex.Vinculo indice = TechCellUserCompanyIndex.descobrir(app, user);
            if (indice != null && indice.empresaUuid != null &&
                    !indice.empresaUuid.trim().isEmpty()) {
                String idIndice = indice.empresaUuid.trim();
                DocumentSnapshot doc = Tasks.await(
                        TechCellCloudSync.firestore(app).collection(ROOT)
                                .document(idIndice).get(Source.SERVER),
                        READ_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                if (doc.exists() && uid.equals(texto(doc.get("owner_uid")))) return doc;
            }
        } catch (Exception ignored) {
            // As regras antigas podem negar o indice. Nao liberar acesso por ele.
        }

        // Ultimo recurso: consulta por owner_uid. So funcionara se as regras
        // publicadas permitirem listar documentos do proprio proprietario.
        QuerySnapshot empresas = Tasks.await(
                TechCellCloudSync.firestore(app).collection(ROOT)
                        .whereEqualTo("owner_uid", uid).limit(2).get(Source.SERVER),
                READ_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (empresas == null || empresas.isEmpty()) return null;
        if (empresas.size() != 1) throw new IllegalStateException(
                "Esta conta possui mais de uma empresa. Recuperacao automatica bloqueada.");
        DocumentSnapshot doc = empresas.getDocuments().get(0);
        return uid.equals(texto(doc.get("owner_uid"))) ? doc : null;
    }

    private static boolean descobrirEmpresaProprietario(Context app, FirebaseUser user, GestaoDbHelper db) throws Exception {
        QuerySnapshot qs;
        try {
            qs = Tasks.await(TechCellCloudSync.firestore(app).collection(ROOT)
                    .whereEqualTo("owner_uid", user.getUid()).limit(2).get(Source.SERVER), READ_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Throwable e) { return false; }
        if (qs == null || qs.isEmpty()) return false;
        if (qs.size() > 1) throw new IllegalStateException("Esta conta administra mais de uma empresa. A seleção de empresa será habilitada no painel do Desenvolvedor.");

        DocumentSnapshot emp = qs.getDocuments().get(0);
        String empresaUuid = emp.getId();
        String filialUuid = texto(emp.get("filial_uuid"));
        if (filialUuid.isEmpty()) filialUuid = empresaUuid;

        SQLiteDatabase sql = db.getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("empresa_uuid", empresaUuid); v.put("filial_uuid", filialUuid);
        v.put("papel_dispositivo", "ADMIN"); v.put("nome_dispositivo", "Acesso remoto");
        v.put("master_tipo", "NUVEM"); v.put("master_host", ""); v.put("master_device_uuid", "");
        v.put("master_name", "Master da loja"); v.put("master_auth_token", "");
        v.put("configurado", 1); v.put("cloud_ativa", 1); v.put("updated_at", System.currentTimeMillis());
        sql.update("sync_context", v, "id=1", null);
        return true;
    }

    public static void encerrar(Context context) {
        if (TechCellDeveloperTestMode.ativo(context) && TechCellDeveloperAccess.ehDesenvolvedor(context)) {
            TechCellDeveloperTestMode.sair(context);
            return;
        }
        try { TechCellCloudSync.auth(context).signOut(); } catch (Throwable ignored) {}
        prefs(context).edit().clear().apply();
        TechCellDeveloperAccess.limpar(context);
    }

    public static boolean temPermissao(Context c, String permissao) {
        Sessao s = sessao(c);
        if (!s.valida) return false;
        if (s.perfil == Perfil.MASTER) return true;
        return TechCellPermissions.contem(s.permissoes, permissao);
    }

    public static boolean podeVender(Context c) { return temPermissao(c, TechCellPermissions.VENDER); }
    public static boolean podeClientes(Context c) { return temPermissao(c, TechCellPermissions.CLIENTES); }
    public static boolean podeProdutos(Context c) { return temPermissao(c, TechCellPermissions.PRODUTOS); }
    public static boolean podeEditarProdutos(Context c) { return temPermissao(c, TechCellPermissions.PRODUTOS_EDITAR); }
    public static boolean podeVerCusto(Context c) { return temPermissao(c, TechCellPermissions.PRODUTOS_CUSTO); }
    public static boolean podeEstoque(Context c) { return temPermissao(c, TechCellPermissions.ESTOQUE); }
    public static boolean podeResumoDia(Context c) { return temPermissao(c, TechCellPermissions.RESUMO_DIA); }
    public static boolean podeFinanceiro(Context c) { return temPermissao(c, TechCellPermissions.FINANCEIRO); }
    public static boolean podeRelatorios(Context c) { return temPermissao(c, TechCellPermissions.RELATORIOS); }
    public static boolean podeFornecedores(Context c) { return temPermissao(c, TechCellPermissions.FORNECEDORES); }
    public static boolean podeHistorico(Context c) { return temPermissao(c, TechCellPermissions.HISTORICO); }
    public static boolean podeResumoFinanceiro(Context c) { return temPermissao(c, TechCellPermissions.LUCRO_CUSTO); }
    public static boolean podeAdministrar(Context c) {
        Sessao sessao = sessao(c);
        return sessao.valida && sessao.perfil == Perfil.MASTER;
    }

    public static String perfilExibicao(Perfil p) {
        if (p == Perfil.MASTER) return "Master";
        if (p == Perfil.GERENTE) return "Gerente";
        if (p == Perfil.CAIXA) return "Caixa";
        return "Sem acesso";
    }

    private static Perfil normalizar(String valor) {
        String p = valor == null ? "" : valor.trim().toUpperCase(Locale.ROOT);
        if ("MASTER".equals(p) || "ADMINISTRADOR".equals(p) || "PROPRIETARIO".equals(p) || "PROPRIETÁRIO".equals(p)) return Perfil.MASTER;
        if ("GERENTE".equals(p)) return Perfil.GERENTE;
        if ("CAIXA".equals(p)) return Perfil.CAIXA;
        return Perfil.NENHUM;
    }

    private static void salvar(Context context, Sessao s) {
        StringBuilder csv = new StringBuilder();
        for (String x : s.permissoes) { if (csv.length() > 0) csv.append(','); csv.append(x); }
        prefs(context).edit()
                .putString("uid", s.uid).putString("empresa_uuid", s.empresaUuid)
                .putString("nome", s.nome).putString("email", s.email)
                .putString("perfil", s.perfil.name()).putBoolean("ativo", s.ativo)
                .putBoolean("proprietario", s.proprietario)
                .putString("permissoes_csv", csv.toString())
                .putLong("validado_em", System.currentTimeMillis()).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }
    private static String texto(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
}
