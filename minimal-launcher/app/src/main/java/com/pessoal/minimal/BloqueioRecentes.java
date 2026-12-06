package com.pessoal.minimal;

import android.accessibilityservice.AccessibilityService;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;

import java.util.Locale;
import java.util.Set;

/**
 * Fecha a tela de apps recentes (o botão de três barras, ou o gesto de deslizar
 * e segurar) assim que ela aparece, devolvendo o celular ao Minimal.
 *
 * Um app comum não consegue desligar esse botão; um serviço de acessibilidade
 * consegue ver qual janela abriu e apertar "início" no lugar do usuário.
 * Só age enquanto o Minimal é a tela inicial e não está em pausa.
 */
public class BloqueioRecentes extends AccessibilityService {

    private static final long VALIDADE_CACHE_MS = 60_000;

    private Set<String> launchers;
    private long launchersLidosEm;

    @Override
    public void onAccessibilityEvent(AccessibilityEvent evento) {
        if (evento.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pacote = evento.getPackageName();
        if (pacote == null || pacote.toString().equals(getPackageName())) return;
        if (!ehRecentes(pacote.toString(), evento.getClassName())) return;
        if (!Estado.ativo(this)) return;
        performGlobalAction(GLOBAL_ACTION_HOME);
    }

    /**
     * Desde o Android 10 a tela de recentes pertence ao launcher original
     * (com.android.quickstep.RecentsActivity), mesmo com outro launcher como
     * padrão; antes disso pertencia à interface do sistema. Com o Minimal no
     * comando, nenhuma janela do launcher original tem motivo para aparecer.
     */
    private boolean ehRecentes(String pacote, CharSequence classe) {
        if (pacote.equals("com.android.systemui")) {
            return classe != null
                    && classe.toString().toLowerCase(Locale.ROOT).contains("recents");
        }
        return launchers().contains(pacote);
    }

    private Set<String> launchers() {
        long agora = SystemClock.elapsedRealtime();
        if (launchers == null || agora - launchersLidosEm > VALIDADE_CACHE_MS) {
            launchers = Estado.outrosLaunchers(this);
            launchersLidosEm = agora;
        }
        return launchers;
    }

    @Override
    public void onInterrupt() { }
}
