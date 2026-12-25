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
//   F n id x y id x y ...   (estado completo dos dedos ativos neste quadro)
//   R                        (cancela tudo)
// Cada dedo é um pointer do mesmo gesto. Quando um dedo entra ou sai, manda POINTER_DOWN ou POINTER_UP
// e logo depois um MOVE com todos os dedos, para os outros continuarem sendo seguidos pelo jogo.
// Erros são gravados em /data/local/tmp/injetor_log.txt.
public class InjetorToque {

    private static final int MAX = 10;
    private static final int ACAO_DOWN = 0, ACAO_UP = 1, ACAO_MOVE = 2, ACAO_CANCEL = 3;
    private static final int ACAO_POINTER_DOWN = 5, ACAO_POINTER_UP = 6;
    private static final String LOG = "/data/local/tmp/injetor_log.txt";

    private static Object gerenciador;
    private static Method injetar;
    private static int n = 0;
    private static final int[] ids = new int[MAX];
    private static final float[] xs = new float[MAX];
    private static final float[] ys = new float[MAX];
    private static long tempoBaixo = 0;
    private static long ultimoTempo = 0;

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
        // o app fechou a conexão: solta qualquer dedo que ficou preso na tela
        try {
            resetar();
        } catch (Exception erro) {
            registrar("saida: " + erro);
        }
    }

    // "R": cancela qualquer toque aberto
    private static void resetar() throws Exception {
        if (n == 0) return;
        enviar(ACAO_CANCEL);
        n = 0;
        registrar("reset");
    }

    private static void quadro(String[] p) throws Exception {
        if (p.length >= 1 && p[0].equals("R")) {
            resetar();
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

        boolean evento = false;

        // posicoes atuais dos dedos que continuam, antes de qualquer entrar/sair:
        // sem isso o POINTER_DOWN/UP sai com os outros dedos na posicao do quadro
        // anterior e o jogo ve um salto deles no MOVE seguinte
        for (int i = 0; i < novo; i++) {
            int k = indice(ids, n, nIds[i]);
            if (k >= 0) {
                xs[k] = nX[i];
                ys[k] = nY[i];
            }
        }

        // 1) primeiro o dedo que saiu da lista é levantado (o jogo nunca vê o velho e o novo juntos)
        //    (de trás para frente, para os índices não se perderem)
        for (int i = n - 1; i >= 0; i--) {
            if (indice(nIds, novo, ids[i]) < 0) {
                evento = true;
                if (n == 1) {
                    enviar(ACAO_UP);
                    n = 0;
                    tempoBaixo = 0;
                } else {
                    enviar(ACAO_POINTER_UP | (i << 8));
                    remover(i);
                }
            }
        }

        // 2) depois, o dedo que entrou na lista desce (POINTER_DOWN com o índice dele)
        for (int i = 0; i < novo; i++) {
            if (indice(ids, n, nIds[i]) < 0 && n < MAX) {
                ids[n] = nIds[i];
                xs[n] = nX[i];
                ys[n] = nY[i];
                n++;
                evento = true;
                if (n == 1) {
                    tempoBaixo = SystemClock.uptimeMillis();
                    enviar(ACAO_DOWN);
                } else {
                    enviar(ACAO_POINTER_DOWN | ((n - 1) << 8));
                }
            }
        }

        // 3) posições novas. Se algum dedo mexeu, ou se entrou/saiu um dedo, manda MOVE com todos os dedos juntos
        boolean mexeu = false;
        for (int i = 0; i < novo; i++) {
            int k = indice(ids, n, nIds[i]);
            if (k >= 0 && (xs[k] != nX[i] || ys[k] != nY[i])) {
                xs[k] = nX[i];
                ys[k] = nY[i];
                mexeu = true;
            }
        }
        if ((mexeu || evento) && n > 0) enviar(ACAO_MOVE);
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
        // dedo entrando/saindo nunca no mesmo milissegundo do evento anterior:
        // com o mesmo tempo o jogo agrupa tudo num quadro so e pode cancelar
        if (acao != ACAO_MOVE && agora <= ultimoTempo) agora = ultimoTempo + 1;
        ultimoTempo = agora;
        if (tempoBaixo == 0) tempoBaixo = agora;
        MotionEvent ev = MotionEvent.obtain(tempoBaixo, agora, acao, n, props, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        injetar.invoke(gerenciador, ev, 0);
        ev.recycle();
    }

    private static void registrar(String texto) {
        // o arquivo recomeça quando passa de 64 KB, para não crescer sem fim
        java.io.File f = new java.io.File(LOG);
        try (PrintWriter w = new PrintWriter(new FileWriter(f, f.length() < 65536))) {
            w.println(texto);
        } catch (Exception ignorado) {
        }
    }
}
