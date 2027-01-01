package com.meuapp.ajustes;

import android.content.SharedPreferences;
import android.util.Base64;
import android.view.KeyEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

// Um perfil do mapeador (botões, analógico e vista) de um jogo.
// As posições são guardadas em fração da tela (0 a 1): mudar a resolução ou o DPI não tira os botões do lugar.
final class Mapa {

    static final int MOUSE_E = 90001, MOUSE_D = 90002, MOUSE_MEIO = 90003,
            MOUSE_4 = 90004, MOUSE_5 = 90005, RODA_CIMA = 90006, RODA_BAIXO = 90007;

    static final String[] TIPOS = {"toque", "segurar", "mira", "alternar", "turbo", "duplo",
            "soltar", "deslizar", "habilidade"};
    static final String[] NOMES_TIPOS = {"Toque", "Segurar", "Mirar e soltar", "Liga/Desliga", "Toque repetido",
            "Toque duplo", "Ao soltar", "Deslizar", "Habilidade"};
    static final String[] AJUDA_TIPOS = {
            "Um toque quando você aperta a tecla.",
            "Clique rápido dá um toque; segurando, o dedo fica apertado até você soltar.",
            "Toca ao apertar (abre a mira). Se você segurou, toca de novo ao soltar (fecha). "
                    + "Clique rápido deixa aberta.",
            "Aperta uma vez para prender, aperta de novo para soltar.",
            "Repete o toque enquanto você segura.",
            "Dois toques rápidos.",
            "Toca só quando você solta a tecla.",
            "Arrasta o dedo na direção escolhida.",
            "Segure a tecla e mire com o mouse dentro do círculo; solte para usar."};

    static class Botao {
        String tipo = "toque";
        String nome = "";
        int tecla = 0;
        float x = 0.5f, y = 0.5f;
        int duracao = 0, atraso = 0, intervalo = 80;
        int tempoMira = 240;                // "mira": segurando mais que isso, toca de novo ao soltar
        int direcao = 0, distancia = 120;   // distância em dp (deslizar e habilidade)
        int precisao = 100;                 // % da sensibilidade da vista enquanto estiver ativo
        int tamanho = 46, alfa = 70;
        boolean segueMira = false;          // o dedo acompanha o mouse (botão de atirar)
        boolean aoSoltar = false;           // toque extra quando a tecla sobe
        int soltarDuracao = 0, soltarAtraso = 0;

        JSONObject json() throws Exception {
            JSONObject o = new JSONObject();
            o.put("tipo", tipo).put("nome", nome).put("tecla", tecla).put("x", x).put("y", y)
                    .put("duracao", duracao).put("atraso", atraso).put("intervalo", intervalo)
                    .put("direcao", direcao).put("distancia", distancia).put("precisao", precisao)
                    .put("tamanho", tamanho).put("alfa", alfa).put("segueMira", segueMira).put("tm", tempoMira).put("v", 2)
                    .put("as", aoSoltar).put("sd", soltarDuracao).put("sa", soltarAtraso);
            return o;
        }

        static Botao de(JSONObject o) {
            Botao b = new Botao();
            b.tipo = o.optString("tipo", "toque");
            b.nome = o.optString("nome", "");
            b.tecla = o.optInt("tecla", 0);
            b.x = (float) o.optDouble("x", 0.5);
            b.y = (float) o.optDouble("y", 0.5);
            b.duracao = o.optInt("duracao", 0);
            if (!o.has("v") && b.duracao == 60) b.duracao = 0;   // perfis da versão anterior
            b.atraso = o.optInt("atraso", 0);
            b.intervalo = Math.max(30, o.optInt("intervalo", 80));
            b.direcao = o.optInt("direcao", 0);
            b.distancia = o.optInt("distancia", 120);
            b.precisao = o.optInt("precisao", 100);
            b.tamanho = o.optInt("tamanho", 46);
            b.alfa = o.optInt("alfa", 70);
            b.aoSoltar = o.optBoolean("as", false);
            b.soltarDuracao = o.optInt("sd", 0);
            b.soltarAtraso = o.optInt("sa", 0);
            b.tempoMira = o.optInt("tm", 240);
            return b;
        }
    }

    final List<Botao> botoes = new ArrayList<>();

    // Analógico (andar)
    boolean joyLigado = false;
    float joyX = 0.17f, joyY = 0.70f;
    int joyRaio = 70;                       // dp (tamanho do círculo)
    int joyExtra = 0;                       // alcance do toque = joyRaio + joyExtra
    final int[] joyTeclas = {KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D};
    int joyCorrer = KeyEvent.KEYCODE_SHIFT_LEFT, joyAndar = 0;
    int joyForcaCorrer = 170, joyForcaAndar = 45;   // % do raio

    // Vista (câmera)
    boolean vistaLigada = false;
    float vistaX = 0.70f, vistaY = 0.45f;
    static final int SENS_PADRAO = 330, SENS_MAX = 1500;
    // 330 desta escala anda igual ao 130 da escala anterior (130 / 500 por contagem do mouse)
    static final float SENS_PASSO = 130f / 500f / 330f;
    int sensX = SENS_PADRAO, sensY = SENS_PADRAO;   // 0 a 1500
    int alfaGeral = 70, tamGeral = 46;      // visibilidade e tamanho aplicados a todos os botões
    boolean inverterY = false;

    String texto() {
        try {
            JSONObject o = new JSONObject();
            JSONArray a = new JSONArray();
            for (Botao b : botoes) a.put(b.json());
            o.put("botoes", a);
            o.put("joy", joyLigado).put("jx", joyX).put("jy", joyY).put("jr", joyRaio).put("je", joyExtra)
                    .put("jw", joyTeclas[0]).put("ja", joyTeclas[1]).put("js", joyTeclas[2]).put("jd", joyTeclas[3])
                    .put("jc", joyCorrer).put("jn", joyAndar).put("jfc", joyForcaCorrer).put("jfa", joyForcaAndar);
            o.put("vista", vistaLigada).put("vx", vistaX).put("vy", vistaY)
                    .put("svx", sensX).put("svy", sensY).put("iy", inverterY)
                    .put("mv", 3).put("esc", 2).put("ag", alfaGeral).put("tg", tamGeral);
            return o.toString();
        } catch (Exception erro) {
            return "{}";
        }
    }

    // 300 era o padrão de antes: vira o padrão novo
    private static int converterSens(int antiga) {
        if (antiga == 300) return SENS_PADRAO;
        return Math.min(SENS_MAX, Math.round(antiga * 330f / 130f));
    }

    static Mapa de(String texto) {
        Mapa m = new Mapa();
        try {
            JSONObject o = new JSONObject(texto);
            JSONArray a = o.optJSONArray("botoes");
            if (a != null) {
                for (int i = 0; i < a.length(); i++) m.botoes.add(Botao.de(a.getJSONObject(i)));
            }
            m.joyLigado = o.optBoolean("joy", false);
            m.joyX = (float) o.optDouble("jx", m.joyX);
            m.joyY = (float) o.optDouble("jy", m.joyY);
            m.joyRaio = o.optInt("jr", m.joyRaio);
            m.joyExtra = o.optInt("je", 0);
            m.joyTeclas[0] = o.optInt("jw", m.joyTeclas[0]);
            m.joyTeclas[1] = o.optInt("ja", m.joyTeclas[1]);
            m.joyTeclas[2] = o.optInt("js", m.joyTeclas[2]);
            m.joyTeclas[3] = o.optInt("jd", m.joyTeclas[3]);
            m.joyCorrer = o.optInt("jc", m.joyCorrer);
            m.joyAndar = o.optInt("jn", m.joyAndar);
            m.joyForcaCorrer = o.optInt("jfc", m.joyForcaCorrer);
            m.joyForcaAndar = o.optInt("jfa", m.joyForcaAndar);
            m.vistaLigada = o.optBoolean("vista", false);
            m.vistaX = (float) o.optDouble("vx", m.vistaX);
            m.vistaY = (float) o.optDouble("vy", m.vistaY);
            if (o.has("svx")) {
                m.sensX = o.optInt("svx", m.sensX);
                m.sensY = o.optInt("svy", m.sensY);
            } else if (o.has("sx")) {   // porcentagem de uma versão anterior
                m.sensX = Math.min(1000, o.optInt("sx", 60) * 5);
                m.sensY = Math.min(1000, o.optInt("sy", 60) * 5);
            }
            // 500 era o padrão antigo (rápido demais): vira 300
            if (!o.has("mv") && m.sensX == 500 && m.sensY == 500) m.sensX = m.sensY = 300;
            // perfil salvo na escala anterior: converte para andar igual
            if (!o.has("esc") && (o.has("svx") || o.has("sx"))) {
                m.sensX = converterSens(m.sensX);
                m.sensY = converterSens(m.sensY);
            }
            // antes o botão de atirar levantava o dedo da vista a cada tiro: agora vem desligado
            if (o.optInt("mv", 0) < 3) {
                for (Botao b : m.botoes) b.segueMira = false;
            }
            m.alfaGeral = o.optInt("ag", m.alfaGeral);
            m.tamGeral = o.optInt("tg", m.tamGeral);
            m.inverterY = o.optBoolean("iy", false);
        } catch (Exception erro) {
            // perfil vazio ou estragado: começa do zero
        }
        return m;
    }

    static Mapa carregar(SharedPreferences p, String pacote, int slot) {
        return de(p.getString("mapa_" + pacote + "_" + slot, "{}"));
    }

    void salvar(SharedPreferences p, String pacote, int slot) {
        p.edit().putString("mapa_" + pacote + "_" + slot, texto()).apply();
    }

    // Código para copiar e compartilhar o perfil (compactado, para ficar curto)
    String codigo() {
        byte[] dados = texto().getBytes();
        Deflater d = new Deflater(Deflater.BEST_COMPRESSION);
        d.setInput(dados);
        d.finish();
        ByteArrayOutputStream saida = new ByteArrayOutputStream();
        byte[] parte = new byte[1024];
        while (!d.finished()) saida.write(parte, 0, d.deflate(parte));
        d.end();
        return "ESP2:" + Base64.encodeToString(saida.toByteArray(), Base64.NO_WRAP);
    }

    static Mapa doCodigo(String c) {
        if (c == null) return null;
        String t = c.trim().replaceAll("\\s", "");
        if (!t.startsWith("ESP1:") && !t.startsWith("ESP2:")) return null;
        try {
            byte[] dados = Base64.decode(t.substring(5), Base64.NO_WRAP);
            if (t.startsWith("ESP1:")) return de(new String(dados));
            Inflater inf = new Inflater();
            inf.setInput(dados);
            ByteArrayOutputStream saida = new ByteArrayOutputStream();
            byte[] parte = new byte[1024];
            while (!inf.finished()) {
                int n = inf.inflate(parte);
                if (n == 0) break;                       // código cortado
                saida.write(parte, 0, n);
                if (saida.size() > 200000) break;
            }
            boolean inteiro = inf.finished();
            inf.end();
            return inteiro ? de(new String(saida.toByteArray())) : null;
        } catch (IllegalArgumentException | DataFormatException erro) {
            return null;
        }
    }

    static String nomeTecla(int k) {
        if (k == 0) return "?";
        switch (k) {
            case MOUSE_E: return "M1";
            case MOUSE_D: return "M2";
            case MOUSE_MEIO: return "M3";
            case MOUSE_4: return "M4";
            case MOUSE_5: return "M5";
            case RODA_CIMA: return "R↑";
            case RODA_BAIXO: return "R↓";
            case KeyEvent.KEYCODE_SPACE: return "Espaço";
            case KeyEvent.KEYCODE_SHIFT_LEFT: return "Shift";
            case KeyEvent.KEYCODE_CTRL_LEFT: return "Ctrl";
            case KeyEvent.KEYCODE_ALT_LEFT: return "Alt";
            case KeyEvent.KEYCODE_TAB: return "Tab";
            case KeyEvent.KEYCODE_GRAVE: return "'";
            default:
                return KeyEvent.keyCodeToString(k).replace("KEYCODE_", "");
        }
    }
}
