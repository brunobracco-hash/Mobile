package com.pessoal.minimal;

import android.app.Notification;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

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

    @Override
    public void onListenerConnected() {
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
        if (adiar <= 0) return;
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
        return favoritos.contains(sbn.getPackageName()) ? 0 : ADIAR_MS;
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
