package com.pessoal.minimal;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.Locale;

/**
 * Previsão do tempo pelo Open-Meteo (gratuito, sem cadastro nem chave).
 * Os métodos que acessam a rede bloqueiam: chame fora da thread principal.
 */
final class Clima {

    private static final Locale PT = new Locale("pt", "BR");

    private Clima() { }

    /** Um lugar encontrado pelo nome. */
    static final class Lugar {
        final double lat, lon;
        final String nome;
        Lugar(double lat, double lon, String nome) {
            this.lat = lat;
            this.lon = lon;
            this.nome = nome;
        }
    }

    /** Baixa a previsão e devolve o JSON (já conferido). */
    static String previsao(double lat, double lon) throws IOException, JSONException {
        String url = String.format(Locale.ROOT,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                        + "&current=temperature_2m,apparent_temperature,relative_humidity_2m,"
                        + "weather_code,wind_speed_10m"
                        + "&hourly=temperature_2m,weather_code,precipitation_probability"
                        + "&daily=weather_code,temperature_2m_max,temperature_2m_min,"
                        + "precipitation_probability_max"
                        + "&timezone=auto&forecast_days=7",
                lat, lon);
        String json = baixar(url);
        new JSONObject(json).getJSONObject("current"); // falha cedo se veio algo estranho
        return json;
    }

    /** Procura uma cidade pelo nome; null se não achar. */
    static Lugar procurarCidade(String nome) throws IOException, JSONException {
        String url = "https://geocoding-api.open-meteo.com/v1/search?count=10&language=pt&name="
                + URLEncoder.encode(nome, "UTF-8");
        JSONObject j = new JSONObject(baixar(url));
        JSONArray r = j.optJSONArray("results");
        if (r == null || r.length() == 0) return null;
        // Nomes repetidos pelo mundo (há "Campinas" fora do Brasil): prefere o Brasil.
        JSONObject c = r.getJSONObject(0);
        for (int i = 0; i < r.length(); i++) {
            if ("BR".equals(r.getJSONObject(i).optString("country_code"))) {
                c = r.getJSONObject(i);
                break;
            }
        }
        return new Lugar(c.getDouble("latitude"), c.getDouble("longitude"), c.getString("name"));
    }

    /** Uma linha curta para a tela inicial: "23° parcialmente nublado". */
    static String resumo(String json) throws JSONException {
        JSONObject agora = new JSONObject(json).getJSONObject("current");
        return graus(agora.getDouble("temperature_2m")) + " "
                + descricao(agora.getInt("weather_code"));
    }

    /** O texto completo da janela de detalhes. */
    static String detalhes(String json) throws JSONException {
        JSONObject j = new JSONObject(json);
        JSONObject agora = j.getJSONObject("current");
        StringBuilder sb = new StringBuilder();

        sb.append("Agora: ").append(graus(agora.getDouble("temperature_2m")))
                .append(", ").append(descricao(agora.getInt("weather_code"))).append('\n')
                .append("Sensação ").append(graus(agora.getDouble("apparent_temperature")))
                .append(" · umidade ").append(agora.getInt("relative_humidity_2m")).append('%')
                .append(" · vento ").append(Math.round(agora.getDouble("wind_speed_10m")))
                .append(" km/h\n");

        // Próximas 12 horas, de 2 em 2. Os horários vêm na hora local do lugar.
        JSONObject h = j.getJSONObject("hourly");
        JSONArray horas = h.getJSONArray("time");
        String horaAtual = agora.getString("time");
        int inicio = 0;
        while (inicio < horas.length() && horas.getString(inicio).compareTo(horaAtual) <= 0) {
            inicio++;
        }
        sb.append("\nPróximas horas\n");
        for (int k = 0, i = inicio; k < 6 && i < horas.length(); k++, i += 2) {
            String hora = horas.getString(i).substring(11, 13) + "h";
            sb.append(String.format(PT, "%-4s %4s  %3s  %s\n",
                    hora,
                    graus(h.getJSONArray("temperature_2m").getDouble(i)),
                    chance(h.getJSONArray("precipitation_probability"), i),
                    descricao(h.getJSONArray("weather_code").getInt(i))));
        }

        JSONObject d = j.getJSONObject("daily");
        JSONArray dias = d.getJSONArray("time");
        sb.append("\nPróximos dias\n");
        for (int i = 0; i < dias.length(); i++) {
            String nome = i == 0 ? "hoje" : i == 1 ? "amanhã"
                    : LocalDate.parse(dias.getString(i)).getDayOfWeek()
                            .getDisplayName(TextStyle.SHORT, PT).replace(".", "");
            sb.append(String.format(PT, "%-6s %4s/%-4s %3s  %s\n",
                    nome,
                    graus(d.getJSONArray("temperature_2m_max").getDouble(i)),
                    graus(d.getJSONArray("temperature_2m_min").getDouble(i)),
                    chance(d.getJSONArray("precipitation_probability_max"), i),
                    descricao(d.getJSONArray("weather_code").getInt(i))));
        }
        sb.append("\nChance de chuva em %. Dados: Open-Meteo.");
        return sb.toString();
    }

    private static String graus(double t) {
        return Math.round(t) + "°";
    }

    private static String chance(JSONArray a, int i) {
        return a.isNull(i) ? "" : a.optInt(i) + "%";
    }

    /** Códigos de tempo da OMM, usados pelo Open-Meteo. */
    static String descricao(int codigo) {
        switch (codigo) {
            case 0: return "céu limpo";
            case 1: return "quase limpo";
            case 2: return "parcialmente nublado";
            case 3: return "nublado";
            case 45: case 48: return "neblina";
            case 51: case 53: case 55: return "garoa";
            case 56: case 57: return "garoa congelante";
            case 61: return "chuva fraca";
            case 63: return "chuva";
            case 65: return "chuva forte";
            case 66: case 67: return "chuva congelante";
            case 71: case 73: case 75: case 77: return "neve";
            case 80: case 81: return "pancadas de chuva";
            case 82: return "temporal";
            case 85: case 86: return "neve";
            case 95: return "trovoadas";
            case 96: case 99: return "trovoadas com granizo";
            default: return "";
        }
    }

    private static String baixar(String endereco) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(endereco).openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(10_000);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }
}
