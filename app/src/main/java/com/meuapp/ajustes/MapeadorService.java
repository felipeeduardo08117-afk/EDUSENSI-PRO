package com.meuapp.ajustes;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

import java.util.HashMap;

// Mouse Pro: mapeador de teclas para toque na tela (sem root).
// Cada tecla guarda em prefs "config", na chave "map_<codigoDaTecla>", um texto:
//   modo|x|y|atrasoMs|duracaoMs|delayDepoisMs|passos
// modo: "tap" (toque rápido), "hold" (segura enquanto a tecla estiver apertada), "macro" (sequência)
// passos (só para macro): "x,y,esperaMs;x,y,esperaMs;..." cada passo toca em (x,y) e espera esperaMs
// Teclas sem mapeamento passam normalmente para o jogo.
public class MapeadorService extends AccessibilityService {

    static final String PREFIXO = "map_";

    // Instância ativa do serviço (null quando o acesso está desligado)
    static MapeadorService ativo;

    private MapeadorOverlay overlay;

    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final HashMap<Integer, Long> ultimoDisparo = new HashMap<>();
    private final HashMap<Integer, Runnable> agendados = new HashMap<>();
    private final HashMap<Integer, GestureDescription.StrokeDescription> segurando = new HashMap<>();
    private final HashMap<Integer, float[]> pontoSegurado = new HashMap<>();

    static class Config {
        String modo = "tap";
        float x, y;
        long atraso, duracao = 60, depois;
        String passos = "";

        static Config ler(String s) {
            if (s == null) return null;
            String[] p = s.split("\\|", -1);
            if (p.length < 7) return null;
            try {
                Config c = new Config();
                c.modo = p[0];
                c.x = Float.parseFloat(p[1]);
                c.y = Float.parseFloat(p[2]);
                c.atraso = Math.max(0, Long.parseLong(p[3]));
                c.duracao = Math.max(1, Long.parseLong(p[4]));
                c.depois = Math.max(0, Long.parseLong(p[5]));
                c.passos = p[6];
                return c;
            } catch (NumberFormatException erro) {
                return null;
            }
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        prefs = getSharedPreferences("config", MODE_PRIVATE);
        ativo = this;
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
            setServiceInfo(info);
        }
    }

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        if (prefs == null) return false;
        if (overlay != null && overlay.aguardandoTecla) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                overlay.tecla(e.getKeyCode());
            }
            return true;
        }
        int tecla = e.getKeyCode();
        Config c = Config.ler(prefs.getString(PREFIXO + tecla, null));
        if (c == null) return false; // não mapeada: o jogo recebe normalmente

        boolean desce = e.getAction() == KeyEvent.ACTION_DOWN;
        boolean sobe = e.getAction() == KeyEvent.ACTION_UP;

        if (desce) {
            if (e.getRepeatCount() > 0) return true; // ignora a repetição automática do teclado
            long agora = SystemClock.uptimeMillis();
            Long ultimo = ultimoDisparo.get(tecla);
            if (ultimo != null && agora - ultimo < c.depois) return true; // delay entre apertos
            ultimoDisparo.put(tecla, agora);

            switch (c.modo) {
                case "hold":
                    agendar(tecla, c.atraso, () -> pressionar(tecla, c.x, c.y));
                    break;
                case "macro":
                    agendar(tecla, c.atraso, () -> macro(c.passos, 0, c.duracao));
                    break;
                default:
                    agendar(tecla, c.atraso, () -> tocar(c.x, c.y, c.duracao));
                    break;
            }
            return true;
        }

        if (sobe) {
            cancelarAgendado(tecla);
            if (c.modo.equals("hold")) soltar(tecla);
            return true;
        }
        return true;
    }

    private void agendar(int tecla, long atraso, Runnable acao) {
        cancelarAgendado(tecla);
        Runnable r = () -> {
            agendados.remove(tecla);
            acao.run();
        };
        agendados.put(tecla, r);
        handler.postDelayed(r, atraso);
    }

    private void cancelarAgendado(int tecla) {
        Runnable r = agendados.remove(tecla);
        if (r != null) handler.removeCallbacks(r);
    }

    // Toque curto
    private void tocar(float x, float y, long duracao) {
        Path caminho = new Path();
        caminho.moveTo(x, y);
        despachar(new GestureDescription.StrokeDescription(caminho, 0, duracao));
    }

    // Começa a pressão do toque longo (hold)
    private void pressionar(int tecla, float x, float y) {
        Path caminho = new Path();
        caminho.moveTo(x, y);
        GestureDescription.StrokeDescription parte =
                new GestureDescription.StrokeDescription(caminho, 0, 50, true);
        segurando.put(tecla, parte);
        pontoSegurado.put(tecla, new float[]{x, y});
        despachar(parte);
    }

    // Solta o toque longo: continua o mesmo traço sem willContinue
    private void soltar(int tecla) {
        GestureDescription.StrokeDescription anterior = segurando.remove(tecla);
        float[] ponto = pontoSegurado.remove(tecla);
        if (anterior == null || ponto == null) return;
        Path fim = new Path();
        fim.moveTo(ponto[0], ponto[1]);
        despachar(anterior.continueStroke(fim, 0, 50, false));
    }

    // Macro: executa os passos um depois do outro
    private void macro(String passos, int indice, long duracao) {
        String[] lista = passos.split(";");
        if (indice >= lista.length) return;
        String[] p = lista[indice].split(",");
        if (p.length != 3) return;
        try {
            float x = Float.parseFloat(p[0]);
            float y = Float.parseFloat(p[1]);
            long espera = Math.max(0, Long.parseLong(p[2]));
            tocar(x, y, duracao);
            handler.postDelayed(() -> macro(passos, indice + 1, duracao), espera);
        } catch (NumberFormatException erro) {
            // passo inválido: para a macro aqui
        }
    }

    private void despachar(GestureDescription.StrokeDescription parte) {
        dispatchGesture(new GestureDescription.Builder().addStroke(parte).build(), null, null);
    }

    // Abre a janela flutuante sobre o jogo
    public void abrirOverlay(String pacote) {
        handler.post(() -> {
            fecharOverlay();
            overlay = new MapeadorOverlay(this, pacote);
            overlay.mostrar();
        });
    }

    public void fecharOverlay() {
        if (overlay != null) {
            overlay.remover();
            overlay = null;
        }
    }

    @Override
    public boolean onUnbind(Intent intent) {
        ativo = null;
        fecharOverlay();
        return super.onUnbind(intent);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent evento) {
        // Só usamos as teclas; os eventos de tela não são necessários.
    }

    @Override
    public void onInterrupt() {
        handler.removeCallbacksAndMessages(null);
        agendados.clear();
        segurando.clear();
        pontoSegurado.clear();
    }
}
