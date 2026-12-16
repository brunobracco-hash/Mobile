package com.pessoal.minimal;

import android.app.Notification;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Deixa passar só as notificações dos apps fixados na tela inicial; as demais
 * são escondidas assim que chegam.
 *
 * Escondidas com "adiar" (snooze), não apagadas: muitos apps, ao ver a
 * notificação apagada, mandam de novo na hora, e cada nova notificação acende a
 * tela, que ficava acendendo e apagando sem parar. Adiada, ela continua oculta
 * mesmo quando o app a atualiza, e o app nem percebe.
 *
 * Sempre passam, para não esconder nada importante: ligações, alarmes,
 * notificações fixas (música tocando, GPS, downloads), o próprio sistema e o
 * app de telefone. Durante uma pausa, ou se o Minimal não for a tela inicial,
 * tudo passa.
 */
public class FiltroNotificacoes extends NotificationListenerService {

    /** Bem longo: na prática, a notificação some até o celular reiniciar. */
    private static final long ADIAR_MS = 30L * 24 * 3600_000;

    /** Resposta de tempoParaEsconder: apagar em vez de adiar. */
    private static final long APAGAR = -1;

    /** No silêncio, um app que reenvia sem parar é adiado só por este tempo. */
    private static final long ADIAR_TEIMOSA_MS = 30 * 60_000;

    private static volatile FiltroNotificacoes ligado;

    /** Quantas vezes cada notificação foi apagada há pouco (para achar as teimosas). */
    private final Map<String, ArrayDeque<Long>> apagadas = new HashMap<>();

    /** Aplica o filtro de novo ao que está na barra (ao ligar o silêncio, por exemplo). */
    static void refiltrar() {
        FiltroNotificacoes f = ligado;
        if (f != null) f.onListenerConnected();
    }

    @Override
    public void onListenerDisconnected() {
        if (ligado == this) ligado = null;
        super.onListenerDisconnected();
    }

    @Override
    public void onListenerConnected() {
        ligado = this;
        // Limpa o que já estava na barra quando o filtro foi ligado.
        try {
            StatusBarNotification[] ativas = getActiveNotifications();
            if (ativas == null) return;
            for (StatusBarNotification sbn : ativas) filtrar(sbn);
        } catch (SecurityException | IllegalStateException e) {
            // Ainda sem acesso: a próxima notificação tenta de novo.
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        filtrar(sbn);
    }

    private void filtrar(StatusBarNotification sbn) {
        long adiar = tempoParaEsconder(sbn);
        if (adiar == 0) return;
        if (adiar == APAGAR) {
            if (!teimosa(sbn.getKey())) {
                try {
                    cancelNotification(sbn.getKey());
                } catch (RuntimeException e) {
                    // acesso revogado no meio do caminho
                }
                return;
            }
            // Reenviada várias vezes seguidas: apagar de novo acenderia a tela a cada
            // vez. Adia por um tempo curto, para ela voltar depois do silêncio.
            adiar = ADIAR_TEIMOSA_MS;
        }
        try {
            snoozeNotification(sbn.getKey(), adiar);
        } catch (RuntimeException e) {
            // Se o celular não aceitar adiar, apaga como antes.
            try {
                cancelNotification(sbn.getKey());
            } catch (RuntimeException e2) {
                // O acesso foi revogado no meio do caminho; nada a fazer.
            }
        }
    }

    /** Por quanto tempo esconder a notificação; 0 = deixa passar. */
    private long tempoParaEsconder(StatusBarNotification sbn) {
        if (!Estado.ativo(this) || sempreLiberada(sbn)) return 0;
        if (Estado.bloqueado(this)) {
            // Durante o bloqueio até as dos favoritos esperam; voltam quando ele acaba.
            return Math.max(60_000, Estado.bloqueioAte(this) - System.currentTimeMillis());
        }
        Set<String> favoritos = Estado.pacotesFavoritos(this);
        if (!favoritos.contains(sbn.getPackageName())) return ADIAR_MS;
        // Silêncio total: as dos favoritos são apagadas, e não adiadas. Adiada, a
        // notificação continuaria escondida a cada atualização do app (uma conversa
        // nova no WhatsApp, por exemplo) mesmo depois de desligar o silêncio.
        return Estado.silencioTotal(this) ? APAGAR : 0;
    }

    /** A mesma notificação já foi apagada 3 vezes nos últimos 2 minutos? */
    private boolean teimosa(String chave) {
        long agora = System.currentTimeMillis();
        ArrayDeque<Long> vezes = apagadas.get(chave);
        if (vezes == null) {
            if (apagadas.size() > 200) apagadas.clear();
            vezes = new ArrayDeque<>();
            apagadas.put(chave, vezes);
        }
        while (!vezes.isEmpty() && agora - vezes.peekFirst() > 120_000) vezes.pollFirst();
        vezes.addLast(agora);
        return vezes.size() > 3;
    }

    /** Ligações, alarmes, telefone, sistema e notificações fixas: sempre passam. */
    private boolean sempreLiberada(StatusBarNotification sbn) {
        String pacote = sbn.getPackageName();
        if (pacote.equals(getPackageName())
                || pacote.equals("android")
                || pacote.equals("com.android.systemui")) {
            return true;
        }
        if (sbn.isOngoing() || !sbn.isClearable()) return true;

        Notification n = sbn.getNotification();
        if (n != null && (Notification.CATEGORY_CALL.equals(n.category)
                || Notification.CATEGORY_ALARM.equals(n.category))) {
            return true;
        }
        return pacote.equals(Estado.discador(this));
    }
}
