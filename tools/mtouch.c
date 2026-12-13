// mtouch.c - cria um touchscreen virtual pelo /dev/uinput (multitoque, protocolo B).
//
// Uso:
//   mtouch LARGURA ALTURA                  -> lê comandos do stdin, uma linha por comando:
//                                             "D slot x y"  aperta o dedo
//                                             "M slot x y"  move o dedo
//                                             "U slot"      solta o dedo
//   mtouch LARGURA ALTURA teste ESPERA     -> espera ESPERA segundos e faz um arraste de teste
//
// Erros aparecem no terminal (Brevent). Compilar: aarch64-linux-gnu-gcc -static -O2 -o mtouch tools/mtouch.c

#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <sys/ioctl.h>
#include <linux/input.h>
#include <linux/uinput.h>

#define MAX_SLOTS 10

static int fd = -1;
static int ativo[MAX_SLOTS];
static int largura, altura;

static void emitir(int tipo, int codigo, int valor) {
    struct input_event ev;
    memset(&ev, 0, sizeof(ev));
    ev.type = tipo;
    ev.code = codigo;
    ev.value = valor;
    if (write(fd, &ev, sizeof(ev)) < 0) perror("write");
}

static void sincronizar(void) {
    emitir(EV_SYN, SYN_REPORT, 0);
}

static int algum_ativo(void) {
    for (int i = 0; i < MAX_SLOTS; i++) if (ativo[i]) return 1;
    return 0;
}

static int criar(void) {
    fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
    if (fd < 0) {
        perror("abrir /dev/uinput");
        return -1;
    }
    ioctl(fd, UI_SET_EVBIT, EV_KEY);
    ioctl(fd, UI_SET_EVBIT, EV_ABS);
    ioctl(fd, UI_SET_EVBIT, EV_SYN);
    ioctl(fd, UI_SET_KEYBIT, BTN_TOUCH);
    ioctl(fd, UI_SET_PROPBIT, INPUT_PROP_DIRECT);

    int eixos[] = {ABS_X, ABS_Y, ABS_MT_SLOT, ABS_MT_TRACKING_ID, ABS_MT_POSITION_X, ABS_MT_POSITION_Y};
    for (unsigned i = 0; i < sizeof(eixos) / sizeof(eixos[0]); i++) {
        ioctl(fd, UI_SET_ABSBIT, eixos[i]);
    }

    struct uinput_user_dev dev;
    memset(&dev, 0, sizeof(dev));
    snprintf(dev.name, UINPUT_MAX_NAME_SIZE, "mtouch-virtual");
    dev.id.bustype = BUS_VIRTUAL;
    dev.id.vendor = 0x1234;
    dev.id.product = 0x5678;
    dev.id.version = 1;
    dev.absmin[ABS_X] = 0;
    dev.absmax[ABS_X] = largura - 1;
    dev.absmin[ABS_Y] = 0;
    dev.absmax[ABS_Y] = altura - 1;
    dev.absmin[ABS_MT_POSITION_X] = 0;
    dev.absmax[ABS_MT_POSITION_X] = largura - 1;
    dev.absmin[ABS_MT_POSITION_Y] = 0;
    dev.absmax[ABS_MT_POSITION_Y] = altura - 1;
    dev.absmin[ABS_MT_SLOT] = 0;
    dev.absmax[ABS_MT_SLOT] = MAX_SLOTS - 1;
    dev.absmin[ABS_MT_TRACKING_ID] = 0;
    dev.absmax[ABS_MT_TRACKING_ID] = 65535;

    if (write(fd, &dev, sizeof(dev)) < 0) {
        perror("configurar uinput");
        return -1;
    }
    if (ioctl(fd, UI_DEV_CREATE) < 0) {
        perror("UI_DEV_CREATE");
        return -1;
    }
    usleep(500000);   // dá tempo para o Android registrar o dispositivo
    return 0;
}

static void apertar(int slot, int x, int y) {
    if (slot < 0 || slot >= MAX_SLOTS) return;
    emitir(EV_ABS, ABS_MT_SLOT, slot);
    emitir(EV_ABS, ABS_MT_TRACKING_ID, slot + 1);
    emitir(EV_ABS, ABS_MT_POSITION_X, x);
    emitir(EV_ABS, ABS_MT_POSITION_Y, y);
    emitir(EV_ABS, ABS_X, x);
    emitir(EV_ABS, ABS_Y, y);
    if (!algum_ativo()) emitir(EV_KEY, BTN_TOUCH, 1);
    ativo[slot] = 1;
    sincronizar();
}

static void mover(int slot, int x, int y) {
    if (slot < 0 || slot >= MAX_SLOTS || !ativo[slot]) return;
    emitir(EV_ABS, ABS_MT_SLOT, slot);
    emitir(EV_ABS, ABS_MT_POSITION_X, x);
    emitir(EV_ABS, ABS_MT_POSITION_Y, y);
    emitir(EV_ABS, ABS_X, x);
    emitir(EV_ABS, ABS_Y, y);
    sincronizar();
}

static void soltar(int slot) {
    if (slot < 0 || slot >= MAX_SLOTS || !ativo[slot]) return;
    emitir(EV_ABS, ABS_MT_SLOT, slot);
    emitir(EV_ABS, ABS_MT_TRACKING_ID, -1);
    ativo[slot] = 0;
    if (!algum_ativo()) emitir(EV_KEY, BTN_TOUCH, 0);
    sincronizar();
}

static void soltar_tudo(void) {
    for (int i = 0; i < MAX_SLOTS; i++) soltar(i);
}

// Arraste de teste: um dedo, da esquerda para a direita no meio da tela, em passos de 8 ms
static void teste(void) {
    int y = altura / 2;
    int x0 = largura / 4;
    int x1 = (largura * 3) / 4;
    apertar(0, x0, y);
    for (int i = 1; i <= 120; i++) {
        int x = x0 + (x1 - x0) * i / 120;
        mover(0, x, y);
        usleep(8000);
    }
    soltar(0);
}

static void processar(const char *linha) {
    int s, x, y;
    if (sscanf(linha, "D %d %d %d", &s, &x, &y) == 3) apertar(s, x, y);
    else if (sscanf(linha, "M %d %d %d", &s, &x, &y) == 3) mover(s, x, y);
    else if (sscanf(linha, "U %d", &s) == 1) soltar(s);
}

int main(int argc, char **argv) {
    if (argc < 3) {
        fprintf(stderr, "uso: mtouch LARGURA ALTURA [teste ESPERA]\n");
        return 1;
    }
    largura = atoi(argv[1]);
    altura = atoi(argv[2]);
    if (largura <= 0 || altura <= 0) {
        fprintf(stderr, "tamanho inválido\n");
        return 1;
    }
    if (criar() < 0) return 2;

    if (argc >= 5 && strcmp(argv[3], "teste") == 0) {
        sleep((unsigned) atoi(argv[4]));
        teste();
    } else {
        char linha[128];
        while (fgets(linha, sizeof(linha), stdin)) processar(linha);
    }

    soltar_tudo();
    ioctl(fd, UI_DEV_DESTROY);
    close(fd);
    return 0;
}
