package com.techcell.caixadaloja;

import android.content.Context;
import android.content.SharedPreferences;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Diagnóstico local: não envia relatórios automaticamente nem inclui senhas ou dados de clientes. */
public final class TechCellSyncDiagnostics {
    private static final String PREF = "techcell_r60_diagnostico";
    private static final int MAX_EVENTS = 120;
    private static final Object LOCK = new Object();
    private TechCellSyncDiagnostics() {}

    public static void registrar(Context context, String etapa, boolean sucesso, long duracaoMs,
                                 int enviados, int recebidos, String erro) {
        synchronized (LOCK) {
            SharedPreferences p = context.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
            long total = p.getLong("total", 0) + 1;
            long falhas = p.getLong("falhas", 0) + (sucesso ? 0 : 1);
            long seq = p.getLong("seq", 0) + 1;
            boolean detalhar = !sucesso || enviados > 0 || recebidos > 0 || seq % 30 == 0;
            String mensagem = erro == null ? "" : erro.replace('\n', ' ').replace('\r', ' ');
            // Evita colocar informações potencialmente pessoais das exceções no relatório.
            if (!mensagem.isEmpty()) mensagem = "Erro registrado; consulte o status da nuvem no aparelho";
            String evento = horario(System.currentTimeMillis()) + " | " + etapa
                    + " | " + (sucesso ? "OK" : "FALHA")
                    + " | " + duracaoMs + " ms | enviados=" + enviados
                    + " | recebidos=" + recebidos + (mensagem.isEmpty() ? "" : " | " + mensagem);
            SharedPreferences.Editor editor = p.edit().putLong("total", total)
                    .putLong("falhas", falhas).putLong("seq", seq)
                    .putLong("ultimo_evento", System.currentTimeMillis());
            if (detalhar) {
                long registro = p.getLong("registro", 0) + 1;
                editor.putLong("registro", registro).putString("evento_" + (registro % MAX_EVENTS), evento);
            }
            editor.apply();
        }
    }

    public static String relatorio(Context context) {
        synchronized (LOCK) {
            SharedPreferences p = context.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
            StringBuilder s = new StringBuilder();
            s.append("TECH CELL ACS - DIAGNOSTICO DE SINCRONIZACAO R60\n");
            s.append("Gerado em: ").append(horario(System.currentTimeMillis())).append("\n");
            s.append("Base de codigo: R57 | verificacao de cadastros: 180 segundos\n");
            s.append("Observacao: contadores de rotinas locais; NAO sao leituras/gravações cobradas pelo Firebase.\n");
            s.append("Operacoes observadas: ").append(p.getLong("total", 0)).append("\n");
            s.append("Falhas observadas: ").append(p.getLong("falhas", 0)).append("\n");
            s.append("Ultimo evento: ").append(horario(p.getLong("ultimo_evento", 0))).append("\n");
            GestaoDbHelper db = new GestaoDbHelper(context);
            try {
                GestaoDbHelper.SyncContext ctx = db.getSyncContext();
                s.append("Papel do dispositivo: ").append(ctx.papelDispositivo).append("\n");
                s.append("Nuvem ativa: ").append(ctx.cloudAtiva).append("\n");
                s.append("Alteracoes locais pendentes: ").append(db.countSyncPendentes()).append("\n");
            } catch (Throwable e) {
                s.append("Status local: indisponivel\n");
            } finally { db.close(); }
            s.append("\nEVENTOS MAIS RECENTES\n");
            long seq = p.getLong("registro", 0);
            for (long i = seq; i > Math.max(0, seq - MAX_EVENTS); i--) {
                String evento = p.getString("evento_" + (i % MAX_EVENTS), "");
                if (!evento.isEmpty()) s.append(evento).append("\n");
            }
            s.append("\nNao inclui dados de clientes, senhas ou identificadores de empresa.\n");
            return s.toString();
        }
    }

    private static String horario(long t) {
        if (t <= 0) return "nao registrado";
        return new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", new Locale("pt", "BR")).format(new Date(t));
    }
}
