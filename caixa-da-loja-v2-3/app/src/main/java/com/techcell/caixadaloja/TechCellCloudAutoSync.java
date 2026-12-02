package com.techcell.caixadaloja;

import android.content.Context;

import java.util.concurrent.atomic.AtomicBoolean;

/** Laço leve de sincronização híbrida: LAN continua ativa e a nuvem cobre o remoto. */
public final class TechCellCloudAutoSync {
    private static final AtomicBoolean RODANDO = new AtomicBoolean(false);
    private static volatile boolean parar;
    private static volatile long ultimoRefreshAcesso;
    private static volatile long ultimaVerificacaoGeral;
    private static final long INTERVALO_GERAL_MS = 180000L;

    private TechCellCloudAutoSync() {}

    public static void garantir(Context context) {
        final Context app = context.getApplicationContext();
        parar = false;
        if (!RODANDO.compareAndSet(false, true)) return;

        new Thread(() -> {
            try {
                while (!parar) {
                    GestaoDbHelper db = new GestaoDbHelper(app);
                    GestaoDbHelper.SyncContext ctx;
                    try { ctx = db.getSyncContext(); }
                    finally { db.close(); }
                    if (!ctx.configurado) break;

                    if (ctx.cloudAtiva && TechCellCloudSync.estaAutenticado(app)) {
                        // O proprietário publica/migra o vínculo conta -> empresa.
                        // Isso permite que um aparelho zerado faça o primeiro login
                        // em outra cidade sem nunca ter visto a LAN do Master.
                        try { TechCellUserCompanyIndex.garantirIndicesSeNecessario(app); }
                        catch (Throwable ignored) {}

                        // Permissões alteradas pelo Master passam a valer sem exigir novo login.
                        long agora = System.currentTimeMillis();
                        if (agora - ultimoRefreshAcesso >= 300000L) {
                            try {
                                TechCellAccess.atualizarDaNuvem(app);
                                ultimoRefreshAcesso = agora;
                            } catch (Throwable ignored) {}
                        }

                        // Cadastros e permissões são conferidos periodicamente;
                        // as vendas permanecem no caminho de envio separado.
                        if (agora - ultimaVerificacaoGeral >= INTERVALO_GERAL_MS) {
                            long inicio = System.currentTimeMillis();
                            try {
                                int enviados = TechCellCloudProductPush.sincronizar(app);
                                TechCellSyncDiagnostics.registrar(app, "ENVIO_PRODUTOS", true,
                                        System.currentTimeMillis() - inicio, enviados, 0, "");
                            } catch (Throwable e) {
                                TechCellSyncDiagnostics.registrar(app, "ENVIO_PRODUTOS", false,
                                        System.currentTimeMillis() - inicio, 0, 0, e.getMessage());
                            }
                        }

                        // Vendas: LAN e nuvem trabalham em paralelo.
                        try {
                            TechCellCloudSaleQueue.Resultado fila = TechCellCloudSaleQueue.sincronizar(app);
                            TechCellSyncDiagnostics.registrar(app, "FILA_VENDAS", fila.ok,
                                    0, fila.enviadas, fila.confirmadas, fila.erro);
                            if (!fila.ok && !"MASTER".equalsIgnoreCase(ctx.papelDispositivo)) {
                                GestaoDbHelper statusDb = new GestaoDbHelper(app);
                                try { statusDb.registrarResultadoEnvioVendas(0, fila.erro); }
                                finally { statusDb.close(); }
                            }
                        } catch (Throwable e) {
                            if (!"MASTER".equalsIgnoreCase(ctx.papelDispositivo)) {
                                GestaoDbHelper statusDb = new GestaoDbHelper(app);
                                try {
                                    String m = e.getMessage();
                                    statusDb.registrarResultadoEnvioVendas(0,
                                            m == null || m.trim().isEmpty() ? e.getClass().getSimpleName() : m.trim());
                                } finally { statusDb.close(); }
                            }
                        }

                        if (agora - ultimaVerificacaoGeral >= INTERVALO_GERAL_MS) {
                            long inicio = System.currentTimeMillis();
                            try {
                                TechCellCloudRealtimeSync.Resultado r = TechCellCloudRealtimeSync.sincronizar(app);
                                TechCellSyncDiagnostics.registrar(app, "CADASTROS_NUVEM", r.ok,
                                        System.currentTimeMillis() - inicio, r.enviados,
                                        r.recebidos + r.vendasRecebidas, r.erro);
                                if (r.ok) ultimaVerificacaoGeral = System.currentTimeMillis();
                            } catch (Throwable e) {
                                TechCellSyncDiagnostics.registrar(app, "CADASTROS_NUVEM", false,
                                        System.currentTimeMillis() - inicio, 0, 0, e.getMessage());
                            }
                            // Em falha, impede nova varredura pesada a cada 3 segundos.
                            if (ultimaVerificacaoGeral < inicio) ultimaVerificacaoGeral = inicio;
                        }

                        if ("MASTER".equalsIgnoreCase(ctx.papelDispositivo)) {
                            long inicio = System.currentTimeMillis();
                            try {
                                TechCellCloudSales.Resultado r = TechCellCloudSales.sincronizar(app, 250);
                                TechCellSyncDiagnostics.registrar(app, "VENDAS_MASTER", r.ok,
                                        System.currentTimeMillis() - inicio, r.vendas, 0, r.mensagem);
                            } catch (Throwable e) {
                                TechCellSyncDiagnostics.registrar(app, "VENDAS_MASTER", false,
                                        System.currentTimeMillis() - inicio, 0, 0, e.getMessage());
                            }
                        }
                    }

                    try { Thread.sleep(3000L); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
                }
            } finally { RODANDO.set(false); }
        }, "TechCell-Cloud-Auto").start();
    }

    public static void parar() { parar = true; }
}
