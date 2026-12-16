package com.pessoal.minimal;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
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
 *
 * Também traz o Minimal para a frente quando a tela apaga, para que o celular
 * desbloqueie nele, e não no app que estava aberto.
 */
public class BloqueioRecentes extends AccessibilityService {

    private static final long VALIDADE_CACHE_MS = 60_000;

    /** O serviço ligado agora, para a tela inicial pedir para abrir o painel. */
    private static volatile BloqueioRecentes ligado;

    private Set<String> launchers;
    private long launchersLidosEm;
    private Set<String> permitidos;
    private long permitidosLidosEm;

    /**
     * Ouve a tela acender, desbloquear e apagar, enquanto o serviço estiver
     * ligado: conta o tempo de tela e volta ao Minimal quando a tela apaga.
     */
    private final BroadcastReceiver telaApagou = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent intent) {
            long agora = System.currentTimeMillis();
            String acao = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(acao)) {
                TempoDeTela.parar(c, agora);
                voltarAoInicioComTelaApagada();
            } else if (Intent.ACTION_USER_PRESENT.equals(acao)) {
                TempoDeTela.iniciar(c, agora);
            } else if (Intent.ACTION_SCREEN_ON.equals(acao) && !telaBloqueada()) {
                // Celular sem senha/padrão: não há "desbloqueio", conta ao acender.
                TempoDeTela.iniciar(c, agora);
            }
        }
    };

    private boolean telaBloqueada() {
        KeyguardManager km = getSystemService(KeyguardManager.class);
        return km != null && km.isKeyguardLocked();
    }

    private boolean telaEmUso() {
        PowerManager pm = getSystemService(PowerManager.class);
        return pm != null && pm.isInteractive() && !telaBloqueada();
    }
    private boolean ouvindoTela;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        ligado = this;
        IntentFilter filtro = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filtro.addAction(Intent.ACTION_SCREEN_ON);
        filtro.addAction(Intent.ACTION_USER_PRESENT);
        TempoDeTela.retomar(this, System.currentTimeMillis(), telaEmUso());
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(telaApagou, filtro, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(telaApagou, filtro);
        }
        ouvindoTela = true;
    }

    @Override
    public void onDestroy() {
        if (ligado == this) ligado = null;
        if (ouvindoTela) {
            try {
                unregisterReceiver(telaApagou);
            } catch (IllegalArgumentException e) {
                // já tinha sido removido
            }
            ouvindoTela = false;
        }
        super.onDestroy();
    }

    /**
     * Com a tela já apagada, abre o Minimal por baixo do bloqueio de tela. Abrir
     * a activity (em vez de "apertar início") não acende a tela; um serviço de
     * acessibilidade ligado tem permissão do Android para abrir telas assim.
     */
    private void voltarAoInicioComTelaApagada() {
        if (!Estado.ativo(this)) return;
        // Em ligação (inclusive pelo WhatsApp), o sensor de proximidade apaga a
        // tela encostada no rosto: o app da ligação precisa continuar na frente.
        AudioManager audio = getSystemService(AudioManager.class);
        if (audio != null) {
            int modo = audio.getMode();
            if (modo == AudioManager.MODE_IN_CALL
                    || modo == AudioManager.MODE_IN_COMMUNICATION
                    || modo == AudioManager.MODE_RINGTONE) {
                return;
            }
        }
        liberadoAte = 0;
        Intent inicio = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .setClass(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        try {
            startActivity(inicio);
        } catch (RuntimeException e) {
            // Se o Android recusar, fica como antes: abre no último app.
        }
    }

    /**
     * Até quando a tela de recentes está liberada (relógio de
     * SystemClock.elapsedRealtime), para o usuário fechar os apps abertos.
     */
    private static volatile long liberadoAte;
    private static final long LIBERACAO_MAXIMA_MS = 2 * 60_000;

    /**
     * Abre a tela de apps recentes sem bloqueá-la, só para fechar apps (no Samsung,
     * botão "Fechar todos"). Tocar num app ali não o abre: volta ao Minimal.
     * O bloqueio volta assim que se sai dela.
     * @return false se o serviço não estiver ligado.
     */
    static boolean abrirRecentesParaFechar() {
        BloqueioRecentes s = ligado;
        if (s == null) return false;
        liberadoAte = SystemClock.elapsedRealtime() + LIBERACAO_MAXIMA_MS;
        if (s.performGlobalAction(GLOBAL_ACTION_RECENTS)) return true;
        liberadoAte = 0;
        return false;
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
        TempoDeTela.visto(this, System.currentTimeMillis());
        // Tela apagada ou bloqueada: não há recentes para fechar, e apertar
        // "início" nessa hora poderia acender a tela à toa.
        PowerManager energia = getSystemService(PowerManager.class);
        if (energia != null && !energia.isInteractive()) return;
        KeyguardManager bloqueio = getSystemService(KeyguardManager.class);
        if (bloqueio != null && bloqueio.isKeyguardLocked()) return;
        CharSequence pacote = evento.getPackageName();
        if (pacote == null) return;
        String p = pacote.toString();

        // Bloqueio total ("bloquear 20 min"): qualquer app fora da lista de
        // permitidos (telefone, relógio, sistema) volta para o Minimal.
        if (Estado.bloqueado(this) && !permitidoNoBloqueio(p) && Estado.ativo(this)) {
            liberadoAte = 0;
            performGlobalAction(GLOBAL_ACTION_HOME);
            return;
        }

        boolean recentes = ehRecentes(p, evento.getClassName());

        if (liberadoAte > 0) {
            boolean dentroDoPrazo = SystemClock.elapsedRealtime() < liberadoAte;
            boolean minimal = p.equals(getPackageName());
            // A interface do sistema e o próprio launcher (a tela de recentes) não
            // contam como saída.
            boolean outroApp = !minimal && !recentes && !p.equals("com.android.systemui")
                    && !launchers().contains(p);
            if (outroApp) {
                // Recentes liberados servem só para fechar apps: abrir um app a
                // partir deles viraria um atalho, então ele volta para o Minimal.
                liberadoAte = 0;
                if (dentroDoPrazo && Estado.ativo(this)) performGlobalAction(GLOBAL_ACTION_HOME);
                return;
            }
            if (minimal) {
                // Voltou para a tela inicial (por exemplo, depois de "Fechar todos").
                liberadoAte = 0;
                return;
            }
            if (dentroDoPrazo) return;
            liberadoAte = 0;
        }

        if (p.equals(getPackageName()) || !recentes) return;
        if (!Estado.ativo(this)) return;
        performGlobalAction(GLOBAL_ACTION_HOME);
    }

    /**
     * Desde o Android 10 a tela de recentes é uma activity do launcher original
     * (com.android.quickstep.RecentsActivity), mesmo com outro launcher como
     * padrão; antes disso pertencia à interface do sistema.
     *
     * Só conta a activity de recentes, não qualquer janela do launcher: alguns
     * celulares abrem janelas dele quando um app entra em tela cheia ou gira,
     * e bloqueá-las tirava o usuário do vídeo.
     */
    private boolean ehRecentes(String pacote, CharSequence classe) {
        if (classe == null) return false;
        boolean nomeDeRecentes = classe.toString().toLowerCase(Locale.ROOT).contains("recents");
        if (!nomeDeRecentes) return false;
        // A interface do sistema também é dona do painel de notificações e dos
        // ajustes rápidos: só antes do Android 10 ela tem uma tela de recentes.
        if (pacote.equals("com.android.systemui")) return Build.VERSION.SDK_INT < 29;
        return launchers().contains(pacote);
    }

    private boolean permitidoNoBloqueio(String pacote) {
        if (Estado.sempreLiberadoNoBloqueio(pacote)) return true;
        long agora = SystemClock.elapsedRealtime();
        if (permitidos == null || agora - permitidosLidosEm > VALIDADE_CACHE_MS) {
            permitidos = Estado.permitidosNoBloqueio(this);
            permitidosLidosEm = agora;
        }
        return permitidos.contains(pacote);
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
