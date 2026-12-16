package com.pessoal.minimal;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.Manifest;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Launcher minimalista: a tela inicial mostra só o relógio e os favoritos;
 * qualquer outro app só é alcançado digitando o nome.
 *
 * Comandos digitados na busca:
 *   "pausa"        devolve o celular ao launcher normal por 30 minutos
 *   "pausa 10"     idem, por 10 minutos ("pausa 2h" para horas)
 *   "desativar"    abre o ajuste do Android para escolher outro launcher
 */
public class MainActivity extends Activity {

    private static final String KEY_FAVORITOS = Estado.KEY_FAVORITOS;
    private static final String KEY_PAUSA_ATE = Estado.KEY_PAUSA_ATE;
    private static final String KEY_JA_PEDIU_PADRAO = "ja_pediu_padrao";
    private static final int PEDIDO_PADRAO = 1;

    private static final int PAUSA_PADRAO_MIN = 30;
    private static final int PAUSA_MAXIMA_MIN = 24 * 60;
    private static final int MAX_RESULTADOS = 8;

    // "pausa 10", "pausa 2h", "bloquear 20 minutos"... (já sem acentos e em minúsculas)
    private static final String TEMPO =
            "(?:\\s+(\\d{1,4})\\s*(m|mins?|minutos?|h|hrs?|horas?)?)?$";
    private static final Pattern COMANDO_PAUSA = Pattern.compile("^paus(?:a|ar)?" + TEMPO);
    private static final Pattern COMANDO_BLOQUEIO = Pattern.compile("^bloque(?:ar|io)?" + TEMPO);
    private static final int BLOQUEIO_PADRAO_MIN = 30;
    private static final int BLOQUEIO_MAXIMO_MIN = 12 * 60;
    private static final int ESCONDER_MIN = 30;
    private static final String KEY_OCULTOS = "ocultos"; // "componente|fim", um por linha

    private static final int BRANCO = Color.WHITE;
    private static final int CINZA = 0xFF8A8A8A;

    /** Um app instalado que pode ser aberto. */
    private static final class App {
        final ComponentName componente;
        final String nome;
        final String nomeBusca;

        App(ComponentName componente, String nome) {
            this.componente = componente;
            this.nome = nome;
            this.nomeBusca = normalizar(nome);
        }
    }

    /** Uma linha na tela: um app ou um comando. */
    private static final class Linha {
        final String texto;
        final Runnable acao;
        final App app; // null para comandos
        Linha(String texto, Runnable acao, App app) {
            this.texto = texto;
            this.acao = acao;
            this.app = app;
        }
    }

    private SharedPreferences prefs;
    private final ExecutorService fundo = Executors.newSingleThreadExecutor();
    private final Handler principal = new Handler(Looper.getMainLooper());

    /** Mexido só na thread principal. */
    private final Map<String, App> apps = new HashMap<>();
    private boolean appsCarregados = false;

    private LinearLayout lista;
    private TextView aviso;
    private TextView clima;
    private ScrollView rolagem;
    private GestureDetector gestos;
    private EditText busca;
    private Runnable primeiraAcao;
    private TextView fecharApps;
    private TextView tempoDeTela;
    private TextView silencio;
    private LinearLayout rodape;

    // ------------------------------------------------------------------ ciclo de vida

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = Estado.prefs(this);
        montarTela();
        repassarSePausado(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (repassarSePausado(intent)) return;
        // Apertar "início" estando já na tela inicial: volta ao estado limpo.
        limparBusca();
    }

    @Override
    protected void onResume() {
        super.onResume();
        principal.removeCallbacks(atualizarTempoDeTela);
        atualizarTempoDeTela.run();
        carregarApps();
        desenhar();
        atualizarClima(false);
        // Na primeira vez, já pede ao Android para virar a tela inicial.
        if (!ehTelaInicialPadrao() && !prefs.getBoolean(KEY_JA_PEDIU_PADRAO, false)) {
            prefs.edit().putBoolean(KEY_JA_PEDIU_PADRAO, true).apply();
            pedirParaSerPadrao();
        }
    }

    @Override
    protected void onActivityResult(int pedido, int resultado, Intent dados) {
        super.onActivityResult(pedido, resultado, dados);
        if (pedido == PEDIDO_PADRAO && !ehTelaInicialPadrao()) {
            // Alguns celulares não mostram a janelinha (ou o usuário recusou):
            // cai no ajuste do sistema, onde sempre dá para escolher.
            abrir(new Intent(Settings.ACTION_HOME_SETTINGS));
        }
        desenhar();
    }

    // ------------------------------------------------------------------ tela inicial padrão

    /** O Minimal é quem o Android abre ao apertar "início"? */
    private boolean ehTelaInicialPadrao() {
        return Estado.ehTelaInicialPadrao(this);
    }

    // ------------------------------------------------------------------ proteções

    /**
     * Abre o ajuste onde se liga um dos serviços. Explica antes o caminho das
     * "configurações restritas": no Android 13+, apps instalados por APK baixado
     * têm acessibilidade e acesso a notificações travados até o usuário liberar.
     */
    private void explicarELigar(String titulo, String passo, Intent ajuste) {
        String texto = passo + "\n\n"
                + "Se a opção aparecer cinza ou disser “configuração restrita”: "
                + "toque em “Informações do app”, depois no menu ⋮ no canto "
                + "de cima e em “Permitir configurações restritas”. "
                + "Então volte e ligue de novo.";
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(titulo)
                .setMessage(texto)
                .setPositiveButton("Abrir ajuste", (d, w) -> {
                    if (!abrir(ajuste)) abrir(new Intent(Settings.ACTION_SETTINGS));
                })
                .setNeutralButton("Informações do app", (d, w) -> abrir(new Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null))))
                .show();
    }

    private void ligarBloqueioDeRecentes() {
        explicarELigar("Bloquear apps recentes",
                "Na próxima tela, entre em “Minimal: bloquear apps recentes” "
                        + "(às vezes dentro de “Apps instalados” ou “Serviços "
                        + "baixados”) e ligue.",
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    private void ligarFiltroDeNotificacoes() {
        Intent ajuste;
        if (Build.VERSION.SDK_INT >= 30) {
            ajuste = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                            new ComponentName(this, FiltroNotificacoes.class).flattenToString());
        } else {
            ajuste = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
        }
        explicarELigar("Filtrar notificações",
                "Na próxima tela, permita o acesso do “Minimal” às notificações. "
                        + "Depois disso só chegam notificações dos apps da tela inicial "
                        + "(ligações e alarmes sempre chegam).",
                ajuste);
    }

    private void pedirParaSerPadrao() {
        if (Build.VERSION.SDK_INT >= 29) {
            RoleManager rm = getSystemService(RoleManager.class);
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME)) {
                try {
                    startActivityForResult(
                            rm.createRequestRoleIntent(RoleManager.ROLE_HOME), PEDIDO_PADRAO);
                    return;
                } catch (ActivityNotFoundException e) {
                    // segue para o ajuste do sistema
                }
            }
        }
        if (!abrir(new Intent(Settings.ACTION_HOME_SETTINGS))) {
            abrir(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        principal.removeCallbacks(atualizarTempoDeTela);
        limparBusca();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        fundo.shutdownNow();
    }

    @Override
    public void onBackPressed() {
        // Um launcher não "volta" para lugar nenhum; voltar só limpa a busca.
        limparBusca();
    }

    // ------------------------------------------------------------------ tela

    private void montarTela() {
        int margem = dp(28);

        LinearLayout raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        raiz.setBackgroundColor(Color.BLACK);
        raiz.setPadding(margem, margem, margem, margem);

        TextClock hora = new TextClock(this);
        hora.setFormat24Hour("HH:mm");
        hora.setFormat12Hour("h:mm");
        hora.setTextColor(BRANCO);
        hora.setTextSize(TypedValue.COMPLEX_UNIT_SP, 56);
        hora.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
        hora.setOnClickListener(v -> abrir(new Intent(AlarmClock.ACTION_SHOW_ALARMS)));

        // Topo: relógio e data à esquerda, círculo do tempo de tela à direita.
        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        topo.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout esquerda = new LinearLayout(this);
        esquerda.setOrientation(LinearLayout.VERTICAL);
        topo.addView(esquerda, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        esquerda.addView(hora);

        TextClock data = new TextClock(this);
        data.setFormat24Hour("EEEE, d 'de' MMMM");
        data.setFormat12Hour("EEEE, d 'de' MMMM");
        data.setTextColor(CINZA);
        data.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        esquerda.addView(data);

        tempoDeTela = new TextView(this);
        tempoDeTela.setGravity(Gravity.CENTER);
        tempoDeTela.setTextColor(BRANCO);
        tempoDeTela.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tempoDeTela.setLineSpacing(0, 0.9f);
        GradientDrawable circulo = new GradientDrawable();
        circulo.setShape(GradientDrawable.OVAL);
        circulo.setStroke(dp(2), 0xFF5A5A5A);
        circulo.setColor(Color.TRANSPARENT);
        tempoDeTela.setBackground(circulo);
        tempoDeTela.setOnClickListener(v -> explicarTempoDeTela());
        topo.addView(tempoDeTela, new LinearLayout.LayoutParams(dp(76), dp(76)));
        raiz.addView(topo);

        clima = new TextView(this);
        clima.setTextColor(CINZA);
        clima.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        clima.setPadding(0, dp(6), 0, dp(6));
        clima.setBackgroundResource(fundoClicavel());
        clima.setOnClickListener(v -> tocarNoClima());
        raiz.addView(clima);

        rolagem = new ScrollView(this);
        rolagem.setFillViewport(true);
        rolagem.setVerticalScrollBarEnabled(false);
        lista = new LinearLayout(this);
        lista.setOrientation(LinearLayout.VERTICAL);
        lista.setGravity(Gravity.CENTER_VERTICAL);
        rolagem.addView(lista, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        raiz.addView(rolagem, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        aviso = new TextView(this);
        aviso.setTextColor(CINZA);
        aviso.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        aviso.setPadding(0, 0, 0, dp(8));
        raiz.addView(aviso);

        fecharApps = new TextView(this);
        fecharApps.setText("fechar apps");
        fecharApps.setTextColor(CINZA);
        fecharApps.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        fecharApps.setPadding(0, dp(8), 0, dp(8));
        fecharApps.setBackgroundResource(fundoClicavel());
        fecharApps.setOnClickListener(v -> fecharAppsAbertos());

        silencio = new TextView(this);
        silencio.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        silencio.setPadding(0, dp(8), dp(12), dp(8));
        silencio.setBackgroundResource(fundoClicavel());
        silencio.setOnClickListener(v -> alternarSilencio());

        // Rodapé: silenciar à esquerda, "fechar apps" no canto direito, com um
        // respiro antes da busca para não tocar num querendo tocar no outro.
        fecharApps.setPadding(dp(12), dp(8), 0, dp(8));
        rodape = new LinearLayout(this);
        rodape.setOrientation(LinearLayout.HORIZONTAL);
        rodape.addView(silencio, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rodape.addView(new View(this), new LinearLayout.LayoutParams(0, 0, 1f));
        rodape.addView(fecharApps, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams espacoRodape = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        espacoRodape.bottomMargin = dp(20);
        raiz.addView(rodape, espacoRodape);

        busca = new EditText(this);
        busca.setHint("buscar app");
        busca.setHintTextColor(0xFF555555);
        busca.setTextColor(BRANCO);
        busca.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        busca.setSingleLine(true);
        busca.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        busca.setImeOptions(EditorInfo.IME_ACTION_GO);
        busca.setBackgroundColor(Color.TRANSPARENT);
        busca.setPadding(0, dp(12), 0, dp(12));
        busca.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { desenhar(); }
        });
        busca.setOnEditorActionListener((v, acao, evento) -> {
            boolean enter = acao == EditorInfo.IME_ACTION_GO
                    || (evento != null && evento.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && evento.getAction() == KeyEvent.ACTION_DOWN);
            if (!enter) return false;
            if (primeiraAcao != null) primeiraAcao.run();
            return true;
        });
        raiz.addView(busca);

        // Android 15 desenha a tela por baixo das barras do sistema: as margens
        // (e o teclado) passam a ser responsabilidade do app.
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            raiz.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets in = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                v.setPadding(margem + in.left, margem + in.top,
                        margem + in.right, margem + in.bottom);
                return WindowInsets.CONSUMED;
            });
        } else {
            raiz.setFitsSystemWindows(true);
        }

        setContentView(raiz);

        // Deslizar o dedo para baixo em qualquer lugar abre o painel de
        // notificações e ajustes rápidos, como no launcher normal.
        gestos = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null) return false;
                float dy = e2.getY() - e1.getY();
                float dx = Math.abs(e2.getX() - e1.getX());
                boolean paraBaixo = dy > dp(80) && dy > 2 * dx && vy > dp(300);
                if (!paraBaixo || rolagem.canScrollVertically(-1)) return false;
                abrirPainel();
                return true;
            }
        });
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent evento) {
        // Só observa: os toques continuam chegando aos itens e à rolagem.
        if (gestos != null) gestos.onTouchEvent(evento);
        return super.dispatchTouchEvent(evento);
    }

    private void abrirPainel() {
        if (BloqueioRecentes.abrirPainel()) return;
        // Sem o serviço de acessibilidade: o caminho antigo, que os launchers usam há anos.
        try {
            Object barra = getSystemService("statusbar");
            Class.forName("android.app.StatusBarManager")
                    .getMethod("expandNotificationsPanel").invoke(barra);
        } catch (Exception e) {
            // Sem como abrir daqui; o gesto do topo da tela continua funcionando.
        }
    }

    private void desenhar() {
        if (lista == null) return;
        lista.removeAllViews();
        primeiraAcao = null;
        atualizarAviso();
        agendarProximaMudanca();

        String consulta = normalizar(busca.getText().toString().trim());
        List<Linha> linhas = consulta.isEmpty() ? favoritos() : resultados(consulta);
        rodape.setVisibility(consulta.isEmpty() ? View.VISIBLE : View.GONE);
        mostrarSilencio();

        if (consulta.isEmpty() && linhas.isEmpty() && appsCarregados) {
            TextView ajuda = new TextView(this);
            ajuda.setTextColor(CINZA);
            ajuda.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            ajuda.setLineSpacing(dp(4), 1f);
            ajuda.setText("Digite o nome de um app para abri-lo.\n\n"
                    + "Toque e segure um resultado para fixá-lo aqui. "
                    + "Só os apps fixados aqui podem mandar notificações.\n\n"
                    + "Digite “pausa” para voltar ao launcher normal por 30 min "
                    + "(ou “pausa 10”, “pausa 2h”).\n\n"
                    + "Digite “bloquear 20 min” para bloquear todos os apps, menos "
                    + "liga\u00e7\u00f5es e telefone.");
            lista.addView(ajuda);
            return;
        }

        boolean grande = consulta.isEmpty();
        for (Linha linha : linhas) lista.addView(criarLinha(linha, grande));
        if (!linhas.isEmpty()) primeiraAcao = linhas.get(0).acao;
    }

    private TextView criarLinha(Linha linha, boolean grande) {
        TextView t = new TextView(this);
        t.setText(linha.texto);
        t.setTextColor(linha.app == null ? CINZA : BRANCO);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, grande ? 28 : 24);
        t.setTypeface(Typeface.create("sans-serif-light",
                linha.app == null ? Typeface.ITALIC : Typeface.NORMAL));
        t.setSingleLine(true);
        t.setPadding(0, dp(10), 0, dp(10));
        t.setBackgroundResource(fundoClicavel());
        t.setOnClickListener(v -> linha.acao.run());
        if (linha.app != null) {
            t.setOnLongClickListener(v -> {
                menuDoApp(linha.app);
                return true;
            });
        }
        return t;
    }

    private void atualizarAviso() {
        aviso.setOnClickListener(null);
        aviso.setClickable(false);
        if (!ehTelaInicialPadrao()) {
            // Sem isto o botão "início" leva ao launcher antigo e o Minimal não prende nada.
            aviso.setText("O Minimal ainda não é a tela inicial do celular, então "
                    + "o botão “início” leva ao launcher antigo. "
                    + "Toque aqui e escolha Minimal.");
            aviso.setTextColor(BRANCO);
            aviso.setOnClickListener(v -> pedirParaSerPadrao());
            aviso.setVisibility(View.VISIBLE);
            return;
        }
        if (Estado.bloqueado(this)) {
            aviso.setText("Bloqueado at\u00e9 " + hora(Estado.bloqueioAte(this))
                    + ". S\u00f3 liga\u00e7\u00f5es e o telefone funcionam.");
            aviso.setTextColor(BRANCO);
            aviso.setVisibility(View.VISIBLE);
            return;
        }
        if (!Estado.bloqueioDeRecentesLigado(this)) {
            aviso.setText("O botão de apps recentes (|||) ainda funciona. "
                    + "Toque aqui para bloqueá-lo.");
            aviso.setTextColor(BRANCO);
            aviso.setOnClickListener(v -> ligarBloqueioDeRecentes());
            aviso.setVisibility(View.VISIBLE);
            return;
        }
        if (!Estado.filtroDeNotificacoesLigado(this)) {
            aviso.setText("Notificações de todos os apps ainda chegam. "
                    + "Toque aqui para deixar só as dos apps da tela inicial.");
            aviso.setTextColor(BRANCO);
            aviso.setOnClickListener(v -> ligarFiltroDeNotificacoes());
            aviso.setVisibility(View.VISIBLE);
            return;
        }
        aviso.setTextColor(CINZA);
        long ate = pausaAte();
        if (ate > System.currentTimeMillis()) {
            String hora = DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(ate));
            aviso.setText("Pausado até " + hora + ".");
            aviso.setVisibility(View.VISIBLE);
        } else {
            aviso.setVisibility(View.GONE);
        }
    }

    private void limparBusca() {
        if (busca == null) return;
        if (busca.length() > 0) busca.setText("");
        busca.clearFocus();
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) imm.hideSoftInputFromWindow(busca.getWindowToken(), 0);
    }

    // ------------------------------------------------------------------ apps

    private void carregarApps() {
        PackageManager pm = getPackageManager();
        String meuPacote = getPackageName();
        fundo.execute(() -> {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> encontrados = pm.queryIntentActivities(i, 0);
            Map<String, App> novos = new HashMap<>();
            for (ResolveInfo ri : encontrados) {
                if (ri.activityInfo == null) continue;
                if (meuPacote.equals(ri.activityInfo.packageName)) continue;
                ComponentName c = new ComponentName(
                        ri.activityInfo.packageName, ri.activityInfo.name);
                CharSequence nome = ri.loadLabel(pm);
                novos.put(c.flattenToString(),
                        new App(c, nome == null ? c.getPackageName() : nome.toString()));
            }
            principal.post(() -> {
                apps.clear();
                apps.putAll(novos);
                appsCarregados = true;
                desenhar();
            });
        });
    }

    private List<Linha> favoritos() {
        List<Linha> linhas = new ArrayList<>();
        if (Estado.bloqueado(this)) {
            // Durante o bloqueio a tela inicial mostra só o telefone.
            for (App app : appsDoTelefone()) linhas.add(linhaDeApp(app));
            return linhas;
        }
        Map<String, Long> ocultos = lerOcultos();
        for (String chave : lerFavoritos()) {
            App app = apps.get(chave);
            if (app != null && !ocultos.containsKey(chave)) linhas.add(linhaDeApp(app));
        }
        return linhas;
    }

    private List<App> appsDoTelefone() {
        String discador = Estado.discador(this);
        List<App> lista = new ArrayList<>();
        for (App app : apps.values()) {
            if (app.componente.getPackageName().equals(discador)) lista.add(app);
        }
        Collections.sort(lista, (a, b) -> a.nomeBusca.compareTo(b.nomeBusca));
        return lista;
    }

    /** O app pode ser aberto agora (não está escondido nem fora do bloqueio)? */
    private boolean disponivel(App app) {
        if (Estado.bloqueado(this)) {
            return app.componente.getPackageName().equals(Estado.discador(this));
        }
        return !lerOcultos().containsKey(app.componente.flattenToString());
    }

    private List<Linha> resultados(String consulta) {
        List<Linha> linhas = new ArrayList<>(comandos(consulta));

        List<App> achados = new ArrayList<>();
        Map<App, Integer> nota = new HashMap<>();
        for (App app : apps.values()) {
            if (!disponivel(app)) continue;
            int n = pontuar(app.nomeBusca, consulta);
            if (n >= 0) {
                achados.add(app);
                nota.put(app, n);
            }
        }
        Collections.sort(achados, (a, b) -> {
            int c = Integer.compare(nota.get(a), nota.get(b));
            return c != 0 ? c : a.nomeBusca.compareTo(b.nomeBusca);
        });
        for (int i = 0; i < achados.size() && i < MAX_RESULTADOS; i++) {
            linhas.add(linhaDeApp(achados.get(i)));
        }
        return linhas;
    }

    /** 0 = começa com a busca; 1 = alguma palavra começa; 2 = contém; -1 = não serve. */
    private static int pontuar(String nome, String consulta) {
        if (nome.startsWith(consulta)) return 0;
        if (nome.contains(" " + consulta)) return 1;
        if (nome.contains(consulta)) return 2;
        return -1;
    }

    private Linha linhaDeApp(App app) {
        return new Linha(app.nome, () -> abrirApp(app), app);
    }

    private void abrirApp(App app) {
        if (!disponivel(app)) {
            Toast.makeText(this, Estado.bloqueado(this)
                    ? "Bloqueado agora: s\u00f3 liga\u00e7\u00f5es e o telefone."
                    : "App escondido por enquanto.", Toast.LENGTH_SHORT).show();
            desenhar();
            return;
        }
        Intent i = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(app.componente)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        if (!abrir(i)) carregarApps();
    }

    private boolean abrir(Intent i) {
        try {
            if ((i.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) == 0) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            startActivity(i);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, "Não foi possível abrir.", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private void menuDoApp(App app) {
        List<String> favs = lerFavoritos();
        String chave = app.componente.flattenToString();
        int pos = favs.indexOf(chave);

        List<String> opcoes = new ArrayList<>();
        List<Runnable> acoes = new ArrayList<>();
        if (pos < 0) {
            opcoes.add("Adicionar à tela inicial");
            acoes.add(() -> { favs.add(chave); salvarFavoritos(favs); });
        } else {
            opcoes.add("Tirar da tela inicial");
            acoes.add(() -> { favs.remove(chave); salvarFavoritos(favs); });
            if (pos > 0) {
                opcoes.add("Mover para cima");
                acoes.add(() -> { Collections.swap(favs, pos, pos - 1); salvarFavoritos(favs); });
            }
            if (pos < favs.size() - 1) {
                opcoes.add("Mover para baixo");
                acoes.add(() -> { Collections.swap(favs, pos, pos + 1); salvarFavoritos(favs); });
            }
        }
        opcoes.add("Esconder por " + ESCONDER_MIN + " min");
        acoes.add(() -> esconder(chave, app.nome));
        opcoes.add("Informações do app");
        acoes.add(() -> abrir(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", app.componente.getPackageName(), null))));

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(app.nome)
                .setItems(opcoes.toArray(new String[0]), (d, qual) -> {
                    acoes.get(qual).run();
                    desenhar();
                })
                .show();
    }

    private List<String> lerFavoritos() {
        String salvo = prefs.getString(KEY_FAVORITOS, "");
        List<String> favs = new ArrayList<>();
        for (String s : salvo.split("\n")) if (!s.isEmpty()) favs.add(s);
        return favs;
    }

    private void salvarFavoritos(List<String> favs) {
        prefs.edit().putString(KEY_FAVORITOS, String.join("\n", favs)).apply();
    }

    // ------------------------------------------------------------------ tempo de tela

    /** Atualiza o círculo agora e de novo a cada 20 s, enquanto a tela estiver visível. */
    private final Runnable atualizarTempoDeTela = new Runnable() {
        @Override
        public void run() {
            mostrarTempoDeTela();
            principal.postDelayed(this, 20_000);
        }
    };

    private void mostrarTempoDeTela() {
        if (tempoDeTela == null) return;
        long ms = TempoDeTela.hoje(this, System.currentTimeMillis());
        if (ms < 0) {
            // Sem "Acesso ao uso" o Android não mostra o registro de uso ao Minimal.
            tempoDeTela.setText("tempo\nde tela");
            tempoDeTela.setTextColor(CINZA);
            return;
        }
        tempoDeTela.setTextColor(BRANCO);
        String total = TempoDeTela.formatar(ms);
        // "37 min" vira "37\nmin"; "2h05" ganha "hoje" embaixo.
        tempoDeTela.setText(total.endsWith(" min")
                ? total.replace(" min", "\nmin") : total + "\nhoje");
    }

    private void explicarTempoDeTela() {
        AlertDialog.Builder b = new AlertDialog.Builder(this,
                android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Tempo de tela");
        long ms = TempoDeTela.hoje(this, System.currentTimeMillis());
        if (ms < 0) {
            b.setMessage("Para contar o tempo de tela, o Minimal l\u00ea o registro de uso "
                    + "que o pr\u00f3prio Android guarda (o mesmo do Bem-estar digital).\n\n"
                    + "Na pr\u00f3xima tela, toque em \u201cMinimal\u201d e ligue "
                    + "\u201cPermitir acesso ao uso\u201d.")
                    .setPositiveButton("Abrir ajuste", (d, w) -> abrirAcessoAoUso())
                    .setNegativeButton("Agora n\u00e3o", null);
        } else {
            long min = ms / 60_000;
            String duracao = min < 60 ? min + " min"
                    : (min / 60) + " h " + (min % 60) + " min";
            b.setMessage("Tempo de tela hoje: " + duracao + ".\n\nConta o tempo com a tela "
                    + "acesa e desbloqueada, em qualquer app, e zera \u00e0 meia-noite.")
                    .setPositiveButton("OK", null);
        }
        b.show();
    }

    private void abrirAcessoAoUso() {
        // Alguns celulares abrem direto na página do Minimal; os outros, na lista.
        Intent direto = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null));
        try {
            startActivity(direto.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException e) {
            abrir(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        }
    }

    // ------------------------------------------------------------------ silenciar tudo

    private void mostrarSilencio() {
        boolean ligado = Estado.silencioTotal(this);
        silencio.setText(ligado ? "\ud83d\udd15 tudo silenciado" : "\ud83d\udd14 s\u00f3 favoritos");
        silencio.setTextColor(ligado ? BRANCO : CINZA);
    }

    private void alternarSilencio() {
        if (!Estado.filtroDeNotificacoesLigado(this)) {
            ligarFiltroDeNotificacoes();
            return;
        }
        boolean ligar = !Estado.silencioTotal(this);
        prefs.edit().putBoolean(Estado.KEY_SILENCIO, ligar).apply();
        if (ligar) FiltroNotificacoes.refiltrar(); // limpa também o que já está na barra
        mostrarSilencio();
        Toast.makeText(this, ligar
                ? "Nenhuma notifica\u00e7\u00e3o passa agora, nem dos favoritos "
                        + "(s\u00f3 liga\u00e7\u00f5es e alarmes)."
                : "Voltaram as notifica\u00e7\u00f5es dos apps da tela inicial.",
                Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------------ fechar apps

    /**
     * Abre a tela de apps recentes com o bloqueio suspenso, para fechar o que
     * estiver aberto. Um app comum não pode fechar outros apps de verdade (tirá-los
     * da lista de recentes é coisa do sistema), então o caminho é abrir a tela do
     * próprio Android. O bloqueio volta assim que se sai dela.
     */
    private void fecharAppsAbertos() {
        limparBusca();
        if (BloqueioRecentes.abrirRecentesParaFechar()) {
            Toast.makeText(this, "Deslize os apps para fechar, ou toque em \u201cFechar "
                    + "todos\u201d. Daqui n\u00e3o d\u00e1 para abrir apps.", Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(this, "O bloqueio de recentes est\u00e1 desligado: toque no "
                    + "bot\u00e3o ||| para ver e fechar os apps abertos.",
                    Toast.LENGTH_LONG).show();
        }
    }

    // ------------------------------------------------------------------ clima

    private static final String KEY_CLIMA_MODO = "clima_modo"; // "local", "cidade" ou ausente
    private static final String KEY_CLIMA_JSON = "clima_json";
    private static final String KEY_CLIMA_EM = "clima_em";
    private static final String KEY_CLIMA_LAT = "clima_lat";
    private static final String KEY_CLIMA_LON = "clima_lon";
    private static final String KEY_CLIMA_CIDADE = "clima_cidade";
    private static final long CLIMA_VALIDADE_MS = 30 * 60_000L;
    private static final int PEDIDO_LOCALIZACAO = 2;

    private boolean buscandoClima = false;

    private void mostrarClima() {
        String modo = prefs.getString(KEY_CLIMA_MODO, null);
        String json = prefs.getString(KEY_CLIMA_JSON, null);
        if (modo == null) {
            clima.setText("clima \u00b7 toque para mostrar");
            return;
        }
        if (json == null) {
            clima.setText(buscandoClima ? "clima \u00b7 carregando\u2026" : "clima \u00b7 toque para tentar de novo");
            return;
        }
        try {
            String texto = Clima.resumo(json);
            String cidade = prefs.getString(KEY_CLIMA_CIDADE, "");
            clima.setText(cidade.isEmpty() ? texto : texto + " \u00b7 " + cidade);
        } catch (Exception e) {
            clima.setText("clima \u00b7 toque para tentar de novo");
        }
    }

    private void tocarNoClima() {
        abrirPainelDoClima();
    }

    // Outras cidades, além da localização: "nome|latitude|longitude", uma por linha.
    private static final String KEY_CLIMA_CIDADES = "clima_cidades";
    private static final String CIDADES_PADRAO =
            "Campinas|-22.9056|-47.0608\n"
            + "S\u00e3o Paulo|-23.5505|-46.6333\n"
            + "S\u00e3o Jo\u00e3o da Boa Vista|-21.9692|-46.7983";

    private List<Clima.Lugar> cidadesSalvas() {
        List<Clima.Lugar> cidades = new ArrayList<>();
        for (String linha : prefs.getString(KEY_CLIMA_CIDADES, CIDADES_PADRAO).split("\n")) {
            String[] partes = linha.split("\\|");
            if (partes.length != 3) continue;
            try {
                cidades.add(new Clima.Lugar(Double.parseDouble(partes[1]),
                        Double.parseDouble(partes[2]), partes[0]));
            } catch (NumberFormatException e) {
                // linha estragada: ignora
            }
        }
        return cidades;
    }

    private void salvarCidades(List<Clima.Lugar> cidades) {
        StringBuilder sb = new StringBuilder();
        for (Clima.Lugar c : cidades) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(c.nome.replace("|", " ")).append('|').append(c.lat).append('|').append(c.lon);
        }
        prefs.edit().putString(KEY_CLIMA_CIDADES, sb.toString()).apply();
    }

    private static String chaveJson(Clima.Lugar c) { return "clima_json:" + c.nome; }
    private static String chaveEm(Clima.Lugar c) { return "clima_em:" + c.nome; }

    private AlertDialog painelClima;

    /** Lista com o clima daqui e das cidades salvas; tocar abre os detalhes. */
    private void abrirPainelDoClima() {
        if (painelClima != null && painelClima.isShowing()) painelClima.dismiss();

        LinearLayout caixa = new LinearLayout(this);
        caixa.setOrientation(LinearLayout.VERTICAL);
        caixa.setPadding(dp(24), dp(8), dp(24), dp(8));

        // A localização do celular (ou a cidade escolhida com "clima <cidade>").
        String modo = prefs.getString(KEY_CLIMA_MODO, null);
        if (modo == null) {
            TextView ativar = linhaDoPainel("usar a localiza\u00e7\u00e3o do celular", null);
            ativar.setOnClickListener(v -> {
                painelClima.dismiss();
                ativarClimaPorLocalizacao();
            });
            caixa.addView(ativar);
        } else {
            String cidade = prefs.getString(KEY_CLIMA_CIDADE, "");
            String titulo = cidade.isEmpty() ? "Aqui" : cidade;
            String json = prefs.getString(KEY_CLIMA_JSON, null);
            TextView aqui = linhaDoPainel(titulo, json);
            aqui.setOnClickListener(v -> {
                String atual = prefs.getString(KEY_CLIMA_JSON, null);
                if (atual == null) atualizarClima(true);
                else mostrarDetalhes(titulo, atual, () -> atualizarClima(true));
            });
            caixa.addView(aqui);
        }

        List<Clima.Lugar> cidades = cidadesSalvas();
        for (Clima.Lugar c : cidades) {
            TextView linha = linhaDoPainel(c.nome, prefs.getString(chaveJson(c), null));
            linha.setOnClickListener(v -> {
                String json = prefs.getString(chaveJson(c), null);
                if (json != null) mostrarDetalhes(c.nome, json, null);
            });
            linha.setOnLongClickListener(v -> {
                perguntarSeRemove(c);
                return true;
            });
            caixa.addView(linha);
            atualizarCidade(c, linha);
        }

        TextView adicionar = linhaDoPainel("+ adicionar cidade", null);
        adicionar.setOnClickListener(v -> pedirNovaCidade());
        caixa.addView(adicionar);

        TextView dica = new TextView(this);
        dica.setText("Toque numa cidade para ver a previs\u00e3o. "
                + "Toque e segure para tir\u00e1-la da lista.");
        dica.setTextColor(CINZA);
        dica.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        dica.setPadding(0, dp(12), 0, 0);
        caixa.addView(dica);

        ScrollView rolar = new ScrollView(this);
        rolar.addView(caixa);
        painelClima = new AlertDialog.Builder(this,
                android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Clima")
                .setView(rolar)
                .setPositiveButton("Fechar", null)
                .show();
    }

    /** "Campinas · 26° nublado" (ou só o texto, para os itens que não são cidades). */
    private TextView linhaDoPainel(String nome, String json) {
        TextView t = new TextView(this);
        t.setTextColor(BRANCO);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        t.setPadding(0, dp(12), 0, dp(12));
        t.setBackgroundResource(fundoClicavel());
        t.setTag(nome);
        preencherLinha(t, json);
        return t;
    }

    private void preencherLinha(TextView t, String json) {
        String nome = (String) t.getTag();
        if (json == null) {
            boolean ehCidade = !nome.startsWith("+") && !nome.startsWith("usar ");
            t.setText(ehCidade ? nome + " \u00b7 carregando\u2026" : nome);
            return;
        }
        try {
            t.setText(nome + " \u00b7 " + Clima.resumo(json));
        } catch (Exception e) {
            t.setText(nome);
        }
    }

    /** Busca a previsão da cidade se a guardada estiver velha, e atualiza a linha. */
    private void atualizarCidade(Clima.Lugar c, TextView linha) {
        long em = prefs.getLong(chaveEm(c), 0);
        boolean temDados = prefs.getString(chaveJson(c), null) != null;
        if (temDados && System.currentTimeMillis() - em < CLIMA_VALIDADE_MS) return;
        fundo.execute(() -> {
            String json = null;
            try {
                json = Clima.previsao(c.lat, c.lon);
            } catch (Exception e) {
                // sem internet: fica o que já estava guardado
            }
            String resultado = json;
            principal.post(() -> {
                if (resultado != null) {
                    prefs.edit().putString(chaveJson(c), resultado)
                            .putLong(chaveEm(c), System.currentTimeMillis()).apply();
                    preencherLinha(linha, resultado);
                } else if (!temDados) {
                    linha.setText(c.nome + " \u00b7 sem conex\u00e3o");
                }
            });
        });
    }

    private void pedirNovaCidade() {
        EditText campo = new EditText(this);
        campo.setHint("nome da cidade");
        campo.setSingleLine(true);
        campo.setTextColor(BRANCO);
        campo.setHintTextColor(0xFF777777);
        campo.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        LinearLayout margem = new LinearLayout(this);
        margem.setPadding(dp(24), dp(8), dp(24), 0);
        margem.addView(campo, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Adicionar cidade")
                .setView(margem)
                .setPositiveButton("Adicionar", (d, w) -> {
                    String nome = campo.getText().toString().trim();
                    if (!nome.isEmpty()) adicionarCidade(nome);
                })
                .setNegativeButton("Cancelar", null)
                .show();
        campo.requestFocus();
    }

    private void adicionarCidade(String nome) {
        Toast.makeText(this, "Procurando " + nome + "\u2026", Toast.LENGTH_SHORT).show();
        fundo.execute(() -> {
            Clima.Lugar lugar = null;
            try {
                lugar = Clima.procurarCidade(nome);
            } catch (Exception e) {
                // tratado abaixo
            }
            Clima.Lugar achado = lugar;
            principal.post(() -> {
                if (achado == null) {
                    Toast.makeText(this, "N\u00e3o achei a cidade \u201c" + nome
                            + "\u201d (ou estou sem internet).", Toast.LENGTH_LONG).show();
                    return;
                }
                List<Clima.Lugar> cidades = cidadesSalvas();
                for (Clima.Lugar c : cidades) {
                    if (c.nome.equalsIgnoreCase(achado.nome)) {
                        Toast.makeText(this, achado.nome + " j\u00e1 est\u00e1 na lista.",
                                Toast.LENGTH_SHORT).show();
                        abrirPainelDoClima();
                        return;
                    }
                }
                cidades.add(achado);
                salvarCidades(cidades);
                abrirPainelDoClima();
            });
        });
    }

    private void perguntarSeRemove(Clima.Lugar cidade) {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Tirar " + cidade.nome + " da lista?")
                .setPositiveButton("Tirar", (d, w) -> {
                    List<Clima.Lugar> cidades = cidadesSalvas();
                    cidades.removeIf(c -> c.nome.equals(cidade.nome));
                    salvarCidades(cidades);
                    prefs.edit().remove(chaveJson(cidade)).remove(chaveEm(cidade)).apply();
                    abrirPainelDoClima();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    /** A previsão completa de um lugar; "atualizar" só aparece para a localização. */
    private void mostrarDetalhes(String titulo, String json, Runnable atualizar) {
        String detalhes;
        try {
            detalhes = Clima.detalhes(json);
        } catch (Exception e) {
            Toast.makeText(this, "Previs\u00e3o indispon\u00edvel agora.", Toast.LENGTH_SHORT).show();
            return;
        }
        TextView texto = new TextView(this);
        texto.setText(detalhes);
        texto.setTypeface(Typeface.MONOSPACE);
        texto.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        texto.setTextColor(BRANCO);
        texto.setPadding(dp(24), dp(12), dp(24), dp(12));
        ScrollView rolar = new ScrollView(this);
        rolar.addView(texto);
        AlertDialog.Builder b = new AlertDialog.Builder(this,
                android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(titulo.equals("Aqui") ? "Clima aqui" : "Clima em " + titulo)
                .setView(rolar)
                .setPositiveButton("Fechar", null);
        if (atualizar != null) b.setNeutralButton("Atualizar", (d, w) -> atualizar.run());
        b.show();
    }

    private void ativarClimaPorLocalizacao() {
        prefs.edit().putString(KEY_CLIMA_MODO, "local").remove(KEY_CLIMA_CIDADE)
                .remove(KEY_CLIMA_JSON).apply();
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION},
                    PEDIDO_LOCALIZACAO);
            return;
        }
        atualizarClima(true);
    }

    @Override
    public void onRequestPermissionsResult(int pedido, String[] permissoes, int[] resultados) {
        super.onRequestPermissionsResult(pedido, permissoes, resultados);
        if (pedido != PEDIDO_LOCALIZACAO) return;
        boolean ok = resultados.length > 0 && resultados[0] == PackageManager.PERMISSION_GRANTED;
        if (ok) {
            atualizarClima(true);
        } else {
            prefs.edit().remove(KEY_CLIMA_MODO).apply();
            mostrarClima();
            Toast.makeText(this, "Sem a localização, digite \u201cclima\u201d e o nome da sua "
                    + "cidade (ex.: clima Curitiba).", Toast.LENGTH_LONG).show();
        }
    }

    private void usarCidade(String nome) {
        buscandoClima = true;
        clima.setText("clima \u00b7 procurando " + nome + "\u2026");
        fundo.execute(() -> {
            Clima.Lugar lugar = null;
            try {
                lugar = Clima.procurarCidade(nome);
            } catch (Exception e) {
                // tratado abaixo como "não achou"
            }
            Clima.Lugar achado = lugar;
            principal.post(() -> {
                buscandoClima = false;
                if (achado == null) {
                    Toast.makeText(this, "N\u00e3o achei a cidade \u201c" + nome + "\u201d.",
                            Toast.LENGTH_LONG).show();
                    mostrarClima();
                    return;
                }
                prefs.edit().putString(KEY_CLIMA_MODO, "cidade")
                        .putString(KEY_CLIMA_CIDADE, achado.nome)
                        .putString(KEY_CLIMA_LAT, String.valueOf(achado.lat))
                        .putString(KEY_CLIMA_LON, String.valueOf(achado.lon))
                        .remove(KEY_CLIMA_JSON).apply();
                atualizarClima(true);
            });
        });
    }

    /** Mostra o que está guardado e, se estiver velho (ou se pedido), busca de novo. */
    private void atualizarClima(boolean forcar) {
        mostrarClima();
        String modo = prefs.getString(KEY_CLIMA_MODO, null);
        if (modo == null || buscandoClima) return;
        boolean velho = System.currentTimeMillis() - prefs.getLong(KEY_CLIMA_EM, 0)
                > CLIMA_VALIDADE_MS;
        if (!forcar && !velho) return;

        buscandoClima = true;
        mostrarClima();
        if ("local".equals(modo)) {
            obterLocalizacao(local -> {
                if (local != null) {
                    prefs.edit().putString(KEY_CLIMA_LAT, String.valueOf(local.getLatitude()))
                            .putString(KEY_CLIMA_LON, String.valueOf(local.getLongitude()))
                            .apply();
                }
                baixarPrevisao();
            });
        } else {
            baixarPrevisao();
        }
    }

    private void baixarPrevisao() {
        String lat = prefs.getString(KEY_CLIMA_LAT, null);
        String lon = prefs.getString(KEY_CLIMA_LON, null);
        if (lat == null || lon == null) {
            buscandoClima = false;
            mostrarClima();
            if ("local".equals(prefs.getString(KEY_CLIMA_MODO, null))) {
                Toast.makeText(this, "N\u00e3o consegui a localiza\u00e7\u00e3o. Ligue a "
                        + "localiza\u00e7\u00e3o ou digite \u201cclima\u201d e a sua cidade.",
                        Toast.LENGTH_LONG).show();
            }
            return;
        }
        fundo.execute(() -> {
            String json = null;
            try {
                json = Clima.previsao(Double.parseDouble(lat), Double.parseDouble(lon));
            } catch (Exception e) {
                // Sem internet: fica o que já estava guardado.
            }
            String resultado = json;
            principal.post(() -> {
                buscandoClima = false;
                if (resultado != null) {
                    prefs.edit().putString(KEY_CLIMA_JSON, resultado)
                            .putLong(KEY_CLIMA_EM, System.currentTimeMillis()).apply();
                }
                mostrarClima();
            });
        });
    }

    /** Localização aproximada; null se não houver nenhuma. Responde na thread principal. */
    private void obterLocalizacao(Consumer<Location> destino) {
        // Responde uma vez só, mesmo que a localização chegue depois do prazo.
        java.util.concurrent.atomic.AtomicBoolean respondido =
                new java.util.concurrent.atomic.AtomicBoolean();
        Consumer<Location> pronto = l -> {
            if (respondido.compareAndSet(false, true)) destino.accept(l);
        };
        LocationManager lm = getSystemService(LocationManager.class);
        if (lm == null) {
            pronto.accept(null);
            return;
        }
        Location melhor = null;
        try {
            for (String p : lm.getProviders(true)) {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (melhor == null || l.getTime() > melhor.getTime())) melhor = l;
            }
        } catch (SecurityException e) {
            pronto.accept(null);
            return;
        }
        if (melhor != null && System.currentTimeMillis() - melhor.getTime() < 3 * 3600_000L) {
            pronto.accept(melhor);
            return;
        }
        Location reserva = melhor;
        String provedor = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                ? LocationManager.NETWORK_PROVIDER
                : lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                        ? LocationManager.GPS_PROVIDER : null;
        if (provedor == null) {
            pronto.accept(reserva);
            return;
        }
        principal.postDelayed(() -> pronto.accept(reserva), 20_000);
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                lm.getCurrentLocation(provedor, null, getMainExecutor(),
                        l -> pronto.accept(l != null ? l : reserva));
            } else {
                lm.requestSingleUpdate(provedor, new LocationListener() {
                    @Override public void onLocationChanged(Location l) { pronto.accept(l); }
                    // Antes do Android 11 estes métodos não têm implementação padrão.
                    @Override public void onStatusChanged(String p, int s, Bundle b) { }
                    @Override public void onProviderEnabled(String p) { }
                    @Override public void onProviderDisabled(String p) { pronto.accept(reserva); }
                }, Looper.getMainLooper());
            }
        } catch (SecurityException | IllegalArgumentException e) {
            pronto.accept(reserva);
        }
    }

    // ------------------------------------------------------------------ esconder e bloquear

    /** Apps escondidos que ainda não voltaram: componente -> fim (ms). */
    private Map<String, Long> lerOcultos() {
        Map<String, Long> ocultos = new HashMap<>();
        long agora = System.currentTimeMillis();
        for (String linha : prefs.getString(KEY_OCULTOS, "").split("\n")) {
            int barra = linha.lastIndexOf('|');
            if (barra <= 0) continue;
            try {
                long fim = Long.parseLong(linha.substring(barra + 1));
                if (fim > agora) ocultos.put(linha.substring(0, barra), fim);
            } catch (NumberFormatException e) {
                // linha estragada: ignora
            }
        }
        return ocultos;
    }

    private void salvarOcultos(Map<String, Long> ocultos) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Long> e : ocultos.entrySet()) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(e.getKey()).append('|').append(e.getValue());
        }
        prefs.edit().putString(KEY_OCULTOS, sb.toString()).apply();
    }

    private void esconder(String chave, String nome) {
        Map<String, Long> ocultos = lerOcultos();
        long fim = System.currentTimeMillis() + ESCONDER_MIN * 60_000L;
        ocultos.put(chave, fim);
        salvarOcultos(ocultos);
        Toast.makeText(this, nome + " escondido at\u00e9 " + hora(fim) + ".",
                Toast.LENGTH_SHORT).show();
    }

    private static String hora(long ms) {
        return DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(ms));
    }

    private void confirmarBloqueio(int minutos) {
        limparBusca();
        long fim = Math.max(Estado.bloqueioAte(this),
                System.currentTimeMillis() + minutos * 60_000L);
        String texto = "At\u00e9 " + hora(fim) + " s\u00f3 funcionam liga\u00e7\u00f5es e o app "
                + "de telefone. As notifica\u00e7\u00f5es (menos liga\u00e7\u00f5es e alarmes) "
                + "esperam o fim do bloqueio.\n\nN\u00e3o d\u00e1 para desfazer antes da hora, "
                + "nem com \u201cpausa\u201d.";
        if (!Estado.bloqueioDeRecentesLigado(this)) {
            texto += "\n\nAten\u00e7\u00e3o: o bloqueio de apps recentes est\u00e1 desligado, "
                    + "ent\u00e3o os apps j\u00e1 abertos continuam acess\u00edveis.";
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Bloquear todos os apps por " + descreverMinutos(minutos) + "?")
                .setMessage(texto)
                .setPositiveButton("Bloquear", (d, w) -> {
                    prefs.edit().putLong(Estado.KEY_BLOQUEIO_ATE, fim)
                            .remove(KEY_PAUSA_ATE).apply();
                    desenhar();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private static int minutosDe(Matcher m, int padrao, int maximo) {
        int minutos = padrao;
        if (m.matches() && m.group(1) != null) {
            minutos = Integer.parseInt(m.group(1));
            if (m.group(2) != null && m.group(2).startsWith("h")) minutos *= 60;
        }
        return Math.max(1, Math.min(minutos, maximo));
    }

    private final Runnable redesenhar = this::desenhar;

    /** Redesenha a tela quando o bloqueio acabar ou um app escondido voltar. */
    private void agendarProximaMudanca() {
        principal.removeCallbacks(redesenhar);
        long agora = System.currentTimeMillis();
        long proxima = Long.MAX_VALUE;
        long bloqueio = Estado.bloqueioAte(this);
        if (bloqueio > agora) proxima = bloqueio;
        for (long fim : lerOcultos().values()) proxima = Math.min(proxima, fim);
        if (proxima != Long.MAX_VALUE) principal.postDelayed(redesenhar, proxima - agora + 500);
    }

    // ------------------------------------------------------------------ comandos

    private List<Linha> comandos(String consulta) {
        List<Linha> linhas = new ArrayList<>();

        boolean bloqueado = Estado.bloqueado(this);

        Matcher b = COMANDO_BLOQUEIO.matcher(consulta);
        boolean digitandoBloqueio = consulta.length() >= 3 && "bloquear".startsWith(consulta);
        if (b.matches() || digitandoBloqueio) {
            int min = minutosDe(b, BLOQUEIO_PADRAO_MIN, BLOQUEIO_MAXIMO_MIN);
            linhas.add(new Linha("bloquear todos os apps por " + descreverMinutos(min),
                    () -> confirmarBloqueio(min), null));
        }

        // Durante o bloqueio não há saída: nem pausa, nem trocar de launcher.
        Matcher m = COMANDO_PAUSA.matcher(consulta);
        boolean digitandoPausa = consulta.length() >= 3 && "pausa".startsWith(consulta);
        if (!bloqueado && (m.matches() || digitandoPausa)) {
            int finalMin = minutosDe(m, PAUSA_PADRAO_MIN, PAUSA_MAXIMA_MIN);
            linhas.add(new Linha("pausar o Minimal por " + descreverMinutos(finalMin),
                    () -> pausar(finalMin), null));
        }

        if (consulta.length() >= 3 && ("fechar".startsWith(consulta)
                || consulta.startsWith("fechar "))) {
            linhas.add(new Linha("fechar apps abertos", this::fecharAppsAbertos, null));
        }

        if (consulta.equals("clima")) {
            linhas.add(new Linha("clima: usar a localização do celular",
                    () -> { limparBusca(); ativarClimaPorLocalizacao(); }, null));
        } else if (consulta.startsWith("clima ")) {
            // O nome da cidade vai como foi digitado, com acentos.
            String digitado = busca.getText().toString().trim();
            String cidade = digitado.substring(digitado.indexOf(' ') + 1).trim();
            if (!cidade.isEmpty()) {
                linhas.add(new Linha("clima: usar a cidade \u201c" + cidade + "\u201d",
                        () -> { limparBusca(); usarCidade(cidade); }, null));
            }
        }

        if (!bloqueado && consulta.length() >= 3 && "desativar".startsWith(consulta)) {
            linhas.add(new Linha("desativar: escolher outro launcher",
                    this::abrirAjusteDeLauncher, null));
        }
        return linhas;
    }

    private static String descreverMinutos(int min) {
        if (min % 60 == 0) {
            int h = min / 60;
            return h == 1 ? "1 hora" : h + " horas";
        }
        return min + " min";
    }

    private void abrirAjusteDeLauncher() {
        limparBusca();
        if (!abrir(new Intent(Settings.ACTION_HOME_SETTINGS))) {
            abrir(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    // ------------------------------------------------------------------ pausa

    private long pausaAte() {
        return prefs.getLong(KEY_PAUSA_ATE, 0);
    }

    private void encerrarPausa() {
        prefs.edit().remove(KEY_PAUSA_ATE).apply();
    }

    private void pausar(int minutos) {
        if (Estado.bloqueado(this)) return;
        ComponentName outro = outroLauncher();
        if (outro == null) {
            Toast.makeText(this, "Nenhum outro launcher encontrado.", Toast.LENGTH_LONG).show();
            abrirAjusteDeLauncher();
            return;
        }
        long ate = System.currentTimeMillis() + minutos * 60_000L;
        prefs.edit().putLong(KEY_PAUSA_ATE, ate).apply();
        limparBusca();
        Toast.makeText(this, "Minimal pausado por " + descreverMinutos(minutos)
                + ". Para voltar antes, abra o app “Minimal”.", Toast.LENGTH_LONG).show();
        abrirLauncher(outro);
    }

    /**
     * Durante a pausa o Minimal continua sendo a tela inicial do Android, mas
     * repassa cada toque em "início" para o launcher original. Assim a pausa
     * acaba sozinha: passado o prazo, o próximo "início" já cai no Minimal.
     *
     * @return true se repassou (e o Minimal não deve aparecer).
     */
    private boolean repassarSePausado(Intent intent) {
        long ate = pausaAte();
        if (ate == 0) return false;
        if (System.currentTimeMillis() >= ate) {
            encerrarPausa();
            return false;
        }
        boolean veioDoInicio = intent != null && intent.hasCategory(Intent.CATEGORY_HOME);
        if (!veioDoInicio) {
            // Aberto pelo ícone no launcher normal: o usuário quer o Minimal de volta.
            encerrarPausa();
            Toast.makeText(this, "Minimal reativado.", Toast.LENGTH_SHORT).show();
            return false;
        }
        ComponentName outro = outroLauncher();
        if (outro == null || !abrirLauncher(outro)) {
            encerrarPausa();
            return false;
        }
        return true;
    }

    private boolean abrirLauncher(ComponentName c) {
        Intent i = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .setComponent(c)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
            overridePendingTransition(0, 0);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    /** O launcher que veio com o celular (ou, na falta dele, qualquer outro instalado). */
    private ComponentName outroLauncher() {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        List<ResolveInfo> candidatos = getPackageManager().queryIntentActivities(i, 0);
        ComponentName qualquer = null;
        for (ResolveInfo ri : candidatos) {
            if (ri.activityInfo == null) continue;
            String pacote = ri.activityInfo.packageName;
            // A "FallbackHome" dos Ajustes só serve para o boot, não é um launcher.
            if (pacote.equals(getPackageName()) || pacote.equals("com.android.settings")) continue;
            ComponentName c = new ComponentName(pacote, ri.activityInfo.name);
            ApplicationInfo ai = ri.activityInfo.applicationInfo;
            if (ai != null && (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) return c;
            if (qualquer == null) qualquer = c;
        }
        return qualquer;
    }

    // ------------------------------------------------------------------ utilidades

    static String normalizar(String s) {
        String semAcento = Normalizer.normalize(s, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        return semAcento.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    private int dp(int valor) {
        return Math.round(valor * getResources().getDisplayMetrics().density);
    }

    private int fundoClicavel() {
        TypedArray a = obtainStyledAttributes(new int[]{android.R.attr.selectableItemBackground});
        int id = a.getResourceId(0, 0);
        a.recycle();
        return id;
    }
}
