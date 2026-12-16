package com.pessoal.minimal;

import android.app.role.RoleManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.provider.AlarmClock;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Estado compartilhado entre a tela inicial e os dois serviços (bloqueio de
 * apps recentes e filtro de notificações). Todos rodam no mesmo processo, então
 * leem as mesmas preferências na hora em que elas mudam.
 */
final class Estado {

    static final String PREFS = "minimal";
    static final String KEY_FAVORITOS = "favoritos";
    static final String KEY_PAUSA_ATE = "pausa_ate";
    static final String KEY_BLOQUEIO_ATE = "bloqueio_ate";
    static final String KEY_SILENCIO = "silencio_total";

    private Estado() { }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Está numa pausa ainda em vigor (o celular voltou ao launcher normal)? */
    static boolean pausado(Context c) {
        return prefs(c).getLong(KEY_PAUSA_ATE, 0) > System.currentTimeMillis();
    }

    /** Fim do bloqueio total ("bloquear 20 min"), ou 0. */
    static long bloqueioAte(Context c) {
        return prefs(c).getLong(KEY_BLOQUEIO_ATE, 0);
    }

    /** Está num bloqueio ainda em vigor: só ligações e o telefone funcionam. */
    static boolean bloqueado(Context c) {
        return bloqueioAte(c) > System.currentTimeMillis();
    }

    /** Botão "silenciar": nenhuma notificação passa, nem dos favoritos (só ligações e alarmes). */
    static boolean silencioTotal(Context c) {
        return prefs(c).getBoolean(KEY_SILENCIO, false);
    }

    /** O app de telefone padrão (discador), ou null. */
    static String discador(Context c) {
        TelecomManager tm = c.getSystemService(TelecomManager.class);
        return tm == null ? null : tm.getDefaultDialerPackage();
    }

    /**
     * Pacotes que continuam funcionando durante o bloqueio: o Minimal, o
     * sistema, o telefone, o relógio (para o alarme tocar), o teclado (para
     * digitar no Minimal) e o launcher original (dono da tela de recentes).
     */
    static Set<String> permitidosNoBloqueio(Context c) {
        Set<String> pacotes = new HashSet<>();
        pacotes.add(c.getPackageName());
        pacotes.add("android");
        pacotes.add("com.android.systemui");
        String d = discador(c);
        if (d != null) pacotes.add(d);
        PackageManager pm = c.getPackageManager();
        for (String acao : new String[]{AlarmClock.ACTION_SHOW_ALARMS, AlarmClock.ACTION_SET_ALARM}) {
            for (ResolveInfo ri : pm.queryIntentActivities(new Intent(acao), 0)) {
                if (ri.activityInfo != null) pacotes.add(ri.activityInfo.packageName);
            }
        }
        InputMethodManager imm = c.getSystemService(InputMethodManager.class);
        if (imm != null) {
            for (InputMethodInfo info : imm.getEnabledInputMethodList()) {
                pacotes.add(info.getPackageName());
            }
        }
        pacotes.addAll(outrosLaunchers(c));
        return pacotes;
    }

    /**
     * Telas de ligação, emergência e permissões, que mudam de nome conforme a
     * marca do celular: reconhecidas pelo nome do pacote.
     */
    static boolean sempreLiberadoNoBloqueio(String pacote) {
        String p = pacote.toLowerCase(Locale.ROOT);
        return p.contains("incallui") || p.contains("telecom") || p.contains("emergency")
                || p.contains("permissioncontroller") || p.contains("packageinstaller");
    }

    /** Pacotes dos apps fixados na tela inicial. */
    static Set<String> pacotesFavoritos(Context c) {
        Set<String> pacotes = new HashSet<>();
        String salvo = prefs(c).getString(KEY_FAVORITOS, "");
        for (String linha : salvo.split("\n")) {
            ComponentName cn = ComponentName.unflattenFromString(linha);
            if (cn != null) pacotes.add(cn.getPackageName());
        }
        return pacotes;
    }

    /**
     * O Minimal está "no comando": é a tela inicial do Android e não está em pausa.
     * Os bloqueios só agem nesse estado, para nunca prender o celular por engano.
     */
    static boolean ativo(Context c) {
        return !pausado(c) && ehTelaInicialPadrao(c);
    }

    /** O Minimal é quem o Android abre ao apertar "início"? */
    static boolean ehTelaInicialPadrao(Context c) {
        if (Build.VERSION.SDK_INT >= 29) {
            RoleManager rm = c.getSystemService(RoleManager.class);
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME)) {
                return rm.isRoleHeld(RoleManager.ROLE_HOME);
            }
        }
        Intent inicio = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo ri = c.getPackageManager()
                .resolveActivity(inicio, PackageManager.MATCH_DEFAULT_ONLY);
        return ri != null && ri.activityInfo != null
                && c.getPackageName().equals(ri.activityInfo.packageName);
    }

    /** Pacotes dos outros launchers instalados (é deles a tela de apps recentes). */
    static Set<String> outrosLaunchers(Context c) {
        Set<String> pacotes = new HashSet<>();
        Intent inicio = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        List<ResolveInfo> lista = c.getPackageManager().queryIntentActivities(inicio, 0);
        for (ResolveInfo ri : lista) {
            if (ri.activityInfo == null) continue;
            String p = ri.activityInfo.packageName;
            // A "FallbackHome" dos Ajustes só serve no boot; bloquear os Ajustes seria um erro.
            if (p.equals(c.getPackageName()) || p.equals("com.android.settings")) continue;
            pacotes.add(p);
        }
        return pacotes;
    }

    static boolean bloqueioDeRecentesLigado(Context c) {
        return servicoListado(c, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                new ComponentName(c, BloqueioRecentes.class));
    }

    static boolean filtroDeNotificacoesLigado(Context c) {
        // Mesma chave usada pelo Android; a constante pública só existe a partir da API 27.
        return servicoListado(c, "enabled_notification_listeners",
                new ComponentName(c, FiltroNotificacoes.class));
    }

    private static boolean servicoListado(Context c, String chave, ComponentName meu) {
        String valor = Settings.Secure.getString(c.getContentResolver(), chave);
        if (valor == null) return false;
        for (String item : valor.split(":")) {
            ComponentName cn = ComponentName.unflattenFromString(item);
            if (meu.equals(cn)) return true;
        }
        return false;
    }
}
