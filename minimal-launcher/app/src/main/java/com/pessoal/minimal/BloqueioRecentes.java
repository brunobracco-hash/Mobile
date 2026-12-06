package com.pessoal.minimal;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.os.Build;
import android.os.PowerManager;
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

    /** O serviço ligado agora, para a tela inicial pedir para abrir o painel. */
    private static volatile BloqueioRecentes ligado;

    private Set<String> launchers;
    private long launchersLidosEm;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        ligado = this;
    }

    @Override
    public void onDestroy() {
        if (ligado == this) ligado = null;
        super.onDestroy();
    }

    /**
     * Abre o painel de notificações e ajustes rápidos (Wi-Fi, brilho...).
     * @return false se o serviço não estiver ligado.
     */
    static boolean abrirPainel() {
        BloqueioRecentes s = ligado;
        return s != null && s.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent evento) {
        if (evento.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        // Tela apagada ou bloqueada: não há recentes para fechar, e apertar
        // "início" nessa hora poderia acender a tela à toa.
        PowerManager energia = getSystemService(PowerManager.class);
        if (energia != null && !energia.isInteractive()) return;
        KeyguardManager bloqueio = getSystemService(KeyguardManager.class);
        if (bloqueio != null && bloqueio.isKeyguardLocked()) return;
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
        // A interface do sistema também é dona do painel de notificações e dos
        // ajustes rápidos: só antes do Android 10 ela tem uma tela de recentes.
        if (pacote.equals("com.android.systemui")) {
            return Build.VERSION.SDK_INT < 29 && classe != null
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
