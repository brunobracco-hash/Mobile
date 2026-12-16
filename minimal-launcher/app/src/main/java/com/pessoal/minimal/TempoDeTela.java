package com.pessoal.minimal;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.os.Build;
import android.os.Process;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Tempo de tela de hoje, lido do registro de uso do próprio Android (o mesmo que
 * o Bem-estar digital usa). Não depende de nenhum serviço do Minimal estar
 * rodando: o Android anota sempre que a tela acende, desbloqueia e apaga, e a
 * conta é refeita a partir dessas anotações a cada vez que a tela inicial pede.
 *
 * Precisa da permissão "Acesso ao uso", dada uma vez nos ajustes.
 */
final class TempoDeTela {

    // Tipos de UsageEvents.Event (as constantes públicas existem desde o Android 9).
    static final int RETOMADO = 1;           // ACTIVITY_RESUMED
    static final int PAUSADO = 2;            // ACTIVITY_PAUSED
    static final int TELA_ACESA = 15;        // SCREEN_INTERACTIVE
    static final int TELA_APAGADA = 16;      // SCREEN_NON_INTERACTIVE
    static final int BLOQUEIO_MOSTRADO = 17; // KEYGUARD_SHOWN
    static final int BLOQUEIO_ESCONDIDO = 18; // KEYGUARD_HIDDEN

    private TempoDeTela() { }

    /** O usuário já deu "Acesso ao uso" ao Minimal? */
    static boolean temAcesso(Context c) {
        AppOpsManager ops = c.getSystemService(AppOpsManager.class);
        if (ops == null) return false;
        int modo = Build.VERSION.SDK_INT >= 29
                ? ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(), c.getPackageName())
                : ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(), c.getPackageName());
        return modo == AppOpsManager.MODE_ALLOWED;
    }

    /** Total de hoje em milissegundos, ou -1 sem acesso. */
    static long hoje(Context c, long agora) {
        if (!temAcesso(c)) return -1;
        UsageStatsManager usm = c.getSystemService(UsageStatsManager.class);
        if (usm == null) return -1;
        long meiaNoite = meiaNoite(agora);
        // Começa um dia antes para saber se a tela já estava acesa à meia-noite.
        UsageEvents eventos = usm.queryEvents(meiaNoite - 24 * 3600_000L, agora);
        List<long[]> lista = new ArrayList<>();
        UsageEvents.Event e = new UsageEvents.Event();
        while (eventos.hasNextEvent()) {
            eventos.getNextEvent(e);
            int tipo = e.getEventType();
            if (tipo == RETOMADO || tipo == PAUSADO || (tipo >= TELA_ACESA && tipo <= BLOQUEIO_ESCONDIDO)) {
                lista.add(new long[]{e.getTimeStamp(), tipo});
            }
        }
        return calcular(lista, meiaNoite, agora);
    }

    /**
     * A conta em si, separada para poder ser testada. Cada item é {horário, tipo},
     * em ordem. Conta o tempo com a tela acesa e desbloqueada, só a partir da
     * meia-noite.
     *
     * Se o celular não registrar os eventos de tela (raro), cai para a soma do
     * tempo em que algum app esteve aberto, que é como o Bem-estar digital conta.
     */
    static long calcular(List<long[]> eventos, long meiaNoite, long agora) {
        boolean temEventosDeTela = false;
        for (long[] ev : eventos) {
            if (ev[1] >= TELA_ACESA) { temEventosDeTela = true; break; }
        }
        return temEventosDeTela
                ? porEventosDeTela(eventos, meiaNoite, agora)
                : porAppsAbertos(eventos, meiaNoite, agora);
    }

    private static long porEventosDeTela(List<long[]> eventos, long meiaNoite, long agora) {
        boolean acesa = false;
        // Sem senha nem deslize não há tela de bloqueio: começa como "desbloqueado".
        boolean bloqueada = false;
        long inicio = 0;
        long total = 0;
        for (long[] ev : eventos) {
            boolean emUsoAntes = acesa && !bloqueada;
            switch ((int) ev[1]) {
                case TELA_ACESA: acesa = true; break;
                case TELA_APAGADA: acesa = false; break;
                case BLOQUEIO_MOSTRADO: bloqueada = true; break;
                case BLOQUEIO_ESCONDIDO: bloqueada = false; break;
                default: continue; // eventos de apps não mudam o estado da tela
            }
            boolean emUsoDepois = acesa && !bloqueada;
            if (!emUsoAntes && emUsoDepois) inicio = ev[0];
            if (emUsoAntes && !emUsoDepois) total += trecho(inicio, ev[0], meiaNoite);
        }
        if (acesa && !bloqueada) total += trecho(inicio, agora, meiaNoite);
        return total;
    }

    private static long porAppsAbertos(List<long[]> eventos, long meiaNoite, long agora) {
        // Uma activity em primeiro plano por vez: do "retomado" ao "pausado" seguinte.
        long inicio = -1;
        long total = 0;
        for (long[] ev : eventos) {
            if (ev[1] == RETOMADO) {
                if (inicio >= 0) total += trecho(inicio, ev[0], meiaNoite);
                inicio = ev[0];
            } else if (ev[1] == PAUSADO && inicio >= 0) {
                total += trecho(inicio, ev[0], meiaNoite);
                inicio = -1;
            }
        }
        if (inicio >= 0) total += trecho(inicio, agora, meiaNoite);
        return total;
    }

    /** A parte de [de, ate) que cai depois da meia-noite. */
    private static long trecho(long de, long ate, long meiaNoite) {
        return Math.max(0, ate - Math.max(de, meiaNoite));
    }

    static long meiaNoite(long agora) {
        ZoneId fuso = ZoneId.systemDefault();
        LocalDate hoje = Instant.ofEpochMilli(agora).atZone(fuso).toLocalDate();
        return hoje.atStartOfDay(fuso).toInstant().toEpochMilli();
    }

    /** "37 min" ou "2h05". */
    static String formatar(long ms) {
        long min = ms / 60_000;
        if (min < 60) return min + " min";
        return (min / 60) + "h" + String.format(Locale.ROOT, "%02d", min % 60);
    }
}
