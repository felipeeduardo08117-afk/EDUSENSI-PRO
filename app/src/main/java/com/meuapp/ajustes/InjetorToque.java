package com.meuapp.ajustes;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;

import java.io.BufferedReader;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.lang.reflect.Method;

// Roda como shell (iniciado pelo Shizuku com app_process). Lê do stdin linhas no formato:
//   F n id x y id x y ...
// onde n é a quantidade de dedos ativos e cada dedo tem um id (slot) e a posição na tela em pixels.
// Injeta no sistema UM fluxo de toque com todos os dedos juntos. Quem sai da lista é levantado.
// Erros são gravados em /data/local/tmp/injetor_log.txt.
public class InjetorToque {

    private static final int MAX = 10;
    private static final int ACAO_DOWN = 0, ACAO_UP = 1, ACAO_MOVE = 2;
    private static final int ACAO_POINTER_DOWN = 5, ACAO_POINTER_UP = 6, ACAO_CANCEL = 3;
    private static final String LOG = "/data/local/tmp/injetor_log.txt";

    private static Object gerenciador;
    private static Method injetar;
    private static int n = 0;
    private static final int[] ids = new int[MAX];
    private static final float[] xs = new float[MAX];
    private static final float[] ys = new float[MAX];
    private static long tempoBaixo = 0;

    public static void main(String[] args) {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Object binder = sm.getMethod("getService", String.class).invoke(null, "input");
            Class<?> iface = Class.forName("android.hardware.input.IInputManager");
            Class<?> stub = Class.forName("android.hardware.input.IInputManager$Stub");
            gerenciador = stub.getMethod("asInterface", android.os.IBinder.class).invoke(null, binder);
            injetar = iface.getMethod("injectInputEvent", InputEvent.class, int.class);
            registrar("iniciado");
        } catch (Exception erro) {
            registrar("falha ao iniciar: " + erro);
            return;
        }

        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(System.in));
            String linha;
            while ((linha = r.readLine()) != null) {
                try {
                    quadro(linha.trim().split("\\s+"));
                } catch (Exception erro) {
                    registrar("quadro: " + erro);
                }
            }
        } catch (Exception erro) {
            registrar("leitura: " + erro);
        }
    }

    // "R": cancela qualquer toque injetado que ainda esteja aberto no sistema
    private static void resetar() throws Exception {
        if (n == 0) {
            ids[0] = 0;
            xs[0] = 0f;
            ys[0] = 0f;
            n = 1;
        }
        enviar(ACAO_CANCEL);
        n = 0;
        registrar("reset");
    }

    private static void quadro(String[] p) throws Exception {
        if (p.length >= 1 && p[0].equals("R")) {
            resetar();
            return;
        }
        // "M acao x y": arraste da seta como EVENTO DE MOUSE (botão esquerdo), não toque. 0=baixo, 2=move, 1=solto
        if (p.length >= 4 && p[0].equals("M")) {
            enviarMouse(Integer.parseInt(p[1]), Float.parseFloat(p[2]), Float.parseFloat(p[3]));
            return;
        }
        if (p.length < 2 || !p[0].equals("F")) return;
        int novo = Math.min(MAX, Integer.parseInt(p[1]));
        int[] nIds = new int[novo];
        float[] nX = new float[novo];
        float[] nY = new float[novo];
        for (int i = 0; i < novo; i++) {
            nIds[i] = Integer.parseInt(p[2 + i * 3]);
            nX[i] = Float.parseFloat(p[3 + i * 3]);
            nY[i] = Float.parseFloat(p[4 + i * 3]);
        }

        // 1) quem entrou na lista é colocado no chão PRIMEIRO (troca de toque sem buraco: o novo entra antes do antigo sair)
        for (int i = 0; i < novo; i++) {
            if (indice(ids, n, nIds[i]) < 0 && n < MAX) {
                ids[n] = nIds[i];
                xs[n] = nX[i];
                ys[n] = nY[i];
                n++;
                if (n == 1) {
                    tempoBaixo = SystemClock.uptimeMillis();
                    enviar(ACAO_DOWN);
                } else {
                    enviar(ACAO_POINTER_DOWN | ((n - 1) << 8));
                }
            }
        }

        // 2) quem saiu da lista é levantado (de trás para frente, para não bagunçar os índices)
        for (int i = n - 1; i >= 0; i--) {
            if (indice(nIds, novo, ids[i]) < 0) {
                if (n == 1) {
                    enviar(ACAO_UP);
                    n = 0;
                } else {
                    enviar(ACAO_POINTER_UP | (i << 8));
                    remover(i);
                }
            }
        }

        // 3) quem continua e mexeu manda MOVE com todos os dedos juntos
        boolean mexeu = false;
        for (int i = 0; i < novo; i++) {
            int k = indice(ids, n, nIds[i]);
            if (k >= 0 && (xs[k] != nX[i] || ys[k] != nY[i])) {
                xs[k] = nX[i];
                ys[k] = nY[i];
                mexeu = true;
            }
        }
        if (mexeu && n > 0) enviar(ACAO_MOVE);
    }

    private static int indice(int[] vetor, int tamanho, int id) {
        for (int i = 0; i < tamanho; i++) {
            if (vetor[i] == id) return i;
        }
        return -1;
    }

    private static void remover(int i) {
        for (int j = i; j < n - 1; j++) {
            ids[j] = ids[j + 1];
            xs[j] = xs[j + 1];
            ys[j] = ys[j + 1];
        }
        n--;
    }

    private static void enviar(int acao) throws Exception {
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[n];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[n];
        for (int i = 0; i < n; i++) {
            props[i] = new MotionEvent.PointerProperties();
            props[i].id = ids[i];
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = xs[i];
            coords[i].y = ys[i];
            coords[i].pressure = 1f;
            coords[i].size = 1f;
        }
        long agora = SystemClock.uptimeMillis();
        MotionEvent ev = MotionEvent.obtain(tempoBaixo, agora, acao, n, props, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        // modo 0 (assíncrono): é o modo com que o arrastar da seta ficou fluido
        injetar.invoke(gerenciador, ev, 0);
        ev.recycle();
    }

    // Evento de mouse (botão esquerdo pressionado). O sistema é que converte esse fluxo em arraste.
    private static long mouseTempo = 0;

    private static void enviarMouse(int acao, float x, float y) throws Exception {
        long agora = SystemClock.uptimeMillis();
        if (acao == 0) mouseTempo = agora;
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[1];
        props[0] = new MotionEvent.PointerProperties();
        props[0].id = 0;
        props[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[1];
        coords[0] = new MotionEvent.PointerCoords();
        coords[0].x = x;
        coords[0].y = y;
        coords[0].pressure = acao == 1 ? 0f : 1f;
        coords[0].size = 1f;
        int botoes = acao == 1 ? 0 : MotionEvent.BUTTON_PRIMARY;
        MotionEvent ev = MotionEvent.obtain(mouseTempo, agora, acao, 1, props, coords,
                0, botoes, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        injetar.invoke(gerenciador, ev, 0);
        ev.recycle();
    }

    private static void registrar(String texto) {
        try (PrintWriter w = new PrintWriter(new FileWriter(LOG, true))) {
            w.println(texto);
        } catch (Exception ignorado) {
        }
    }
}
