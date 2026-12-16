package com.pessoal.minimal;

import android.content.Context;
import android.content.SharedPreferences;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Soma o tempo de tela do dia: do desbloqueio até a tela apagar. Zera à
 * meia-noite (uma sessão que atravessa a meia-noite conta só a parte de hoje).
 *
 * O serviço de acessibilidade avisa quando a contagem começa e para; a tela
 * inicial só lê o total. Tudo fica nas preferências, para sobreviver se o
 * Android encerrar o serviço.
 */
final class TempoDeTela {

    private static final String KEY_DIA = "tela_dia";          // "2026-12-16"
    private static final String KEY_TOTAL = "tela_total_ms";   // total do dia, sem a sessão atual
    private static final String KEY_INICIO = "tela_inicio";    // início da sessão atual, ou 0
    private static final String KEY_VISTO = "tela_visto";      // último sinal de uso

    private TempoDeTela() { }

    /** Tela desbloqueada: começa a contar (se ainda não estiver contando). */
    static synchronized void iniciar(Context c, long agora) {
        SharedPreferences p = Estado.prefs(c);
        if (p.getLong(KEY_INICIO, 0) == 0) {
            p.edit().putLong(KEY_INICIO, agora).putLong(KEY_VISTO, agora).apply();
        }
    }

    /** Tela apagou: soma a sessão ao total do dia. */
    static synchronized void parar(Context c, long agora) {
        SharedPreferences p = Estado.prefs(c);
        long inicio = p.getLong(KEY_INICIO, 0);
        if (inicio == 0) return;
        somar(p, inicio, agora);
        p.edit().putLong(KEY_INICIO, 0).apply();
    }

    /** Sinal de que o celular está em uso; serve para não contar tempo à toa se o serviço morrer. */
    static synchronized void visto(Context c, long agora) {
        SharedPreferences p = Estado.prefs(c);
        if (p.getLong(KEY_INICIO, 0) != 0 && agora - p.getLong(KEY_VISTO, 0) > 30_000) {
            p.edit().putLong(KEY_VISTO, agora).apply();
        }
    }

    /**
     * O serviço acabou de (re)ligar. Se uma sessão ficou aberta porque o Android
     * o encerrou no meio, ela é fechada no último sinal de uso, e não agora: o
     * celular pode ter passado horas apagado nesse meio-tempo.
     */
    static synchronized void retomar(Context c, long agora, boolean telaEmUso) {
        SharedPreferences p = Estado.prefs(c);
        long inicio = p.getLong(KEY_INICIO, 0);
        if (inicio != 0) {
            long visto = Math.max(inicio, p.getLong(KEY_VISTO, inicio));
            somar(p, inicio, Math.min(agora, visto + 60_000));
            p.edit().putLong(KEY_INICIO, 0).apply();
        }
        if (telaEmUso) iniciar(c, agora);
    }

    /** Total de hoje, em milissegundos, contando a sessão em andamento. */
    static synchronized long hoje(Context c, long agora) {
        SharedPreferences p = Estado.prefs(c);
        ZoneId fuso = ZoneId.systemDefault();
        LocalDate hoje = Instant.ofEpochMilli(agora).atZone(fuso).toLocalDate();
        long total = hoje.toString().equals(p.getString(KEY_DIA, "")) ? p.getLong(KEY_TOTAL, 0) : 0;
        long inicio = p.getLong(KEY_INICIO, 0);
        if (inicio != 0) {
            long meiaNoite = hoje.atStartOfDay(fuso).toInstant().toEpochMilli();
            total += Math.max(0, agora - Math.max(inicio, meiaNoite));
        }
        return total;
    }

    /** Soma [de, ate) ao dia certo, dividindo na meia-noite. Só o dia mais recente fica guardado. */
    private static void somar(SharedPreferences p, long de, long ate) {
        ZoneId fuso = ZoneId.systemDefault();
        while (de < ate) {
            LocalDate dia = Instant.ofEpochMilli(de).atZone(fuso).toLocalDate();
            long fimDoDia = dia.plusDays(1).atStartOfDay(fuso).toInstant().toEpochMilli();
            long ateAqui = Math.min(ate, fimDoDia);

            String guardado = p.getString(KEY_DIA, "");
            String esteDia = dia.toString();
            int comparacao = esteDia.compareTo(guardado); // datas ISO comparam como texto
            if (comparacao > 0) {
                p.edit().putString(KEY_DIA, esteDia).putLong(KEY_TOTAL, ateAqui - de).apply();
            } else if (comparacao == 0) {
                p.edit().putLong(KEY_TOTAL, p.getLong(KEY_TOTAL, 0) + (ateAqui - de)).apply();
            } // um dia mais antigo que o guardado já não interessa
            de = ateAqui;
        }
    }

    /** "37 min" ou "2h05". */
    static String formatar(long ms) {
        long min = ms / 60_000;
        if (min < 60) return min + " min";
        return (min / 60) + "h" + String.format(java.util.Locale.ROOT, "%02d", min % 60);
    }
}
