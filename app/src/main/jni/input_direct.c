/*
 * inputdirect -- root helper behind "keyboard/mouse directly to a chosen app".
 *
 * Modelled on Anland's input_grab.c:
 *   - the app cannot open /dev/input or /dev/uinput, so it launches this ELF
 *     through `su -c`; the helper opens the physical devices in the root
 *     context, takes an exclusive EVIOCGRAB on keyboards and relative mice,
 *     and creates a clean virtual keyboard/mouse through /dev/uinput;
 *   - grabbed events are replayed into the virtual devices, so Android sees
 *     only the clean virtual pair and the focused target app receives them;
 *   - an optional --filter-system drops Home / Recents / Search style keys
 *     before replay, keeping Android's navigation out of the target app;
 *   - safety hatches:
 *       1. EVIOCGRAB hangs off the open file description: closing the helper
 *          (crash / SIGKILL) releases every grab in the kernel;
 *       2. stdin is a heartbeat pipe; EOF or 6 s of silence releases all grabs;
 *       3. holding Volume Up + Volume Down on any keyboard/volume node exits;
 *       4. held keys/buttons are explicitly released on exit so nothing stays
 *          stuck in the target app;
 *       5. the helper never reads its own virtual devices (name/vendor filter).
 *
 *   usage: libinputdirect.so [--filter-system] [dinput_token=<token>]
 *   stdout protocol: READY <count> / ERROR <reason> / BYE <reason>
 */
#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <poll.h>
#include <signal.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>

#ifdef __ANDROID__
#include <android/log.h>
#define TAG "DirectInputHelper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)
#else
#define LOGI(...) ((void)0)
#define LOGE(...) ((void)0)
#endif

#define BITS_PER_LONG (8 * (int)sizeof(unsigned long))
#define NBITS(x) ((((x) - 1) / BITS_PER_LONG) + 1)
#define TEST_BIT(bit, arr) \
    (((arr)[(bit) / BITS_PER_LONG] >> ((bit) % BITS_PER_LONG)) & 1UL)
#define MAX_DEVICES 32
#define MAX_WATCHERS 16
#define HEARTBEAT_TIMEOUT_MS 6000
#define RESCAN_INTERVAL_MS 2000
#define POLL_SLICE_MS 250
#define EVENT_BATCH 64

#define VIRTUAL_VENDOR 0x1d1a
#define VIRTUAL_PRODUCT_KBD 0x0001
#define VIRTUAL_PRODUCT_MOUSE 0x0002
#define VIRTUAL_PRODUCT_GAMEPAD 0x0003
#define VIRTUAL_NAME_KBD "DirectInput Virtual Keyboard"
#define VIRTUAL_NAME_MOUSE "DirectInput Virtual Mouse"
#define VIRTUAL_NAME_GAMEPAD "DirectInput Virtual Gamepad"

#define GAMEPAD_STICK_FULL 30000
#define GAMEPAD_LOOK_SCALE 300
#define GAMEPAD_LOOK_RECENTER_MS 60
#define MAX_GAMEPAD_RULES 128

/* Action IDs shared with the app's MappingStore (mapping.conf).
 * Keep these values in sync with app/src/main/java/com/anland/directinput/MappingStore.java. */
enum gamepad_action {
    GP_ACTION_NONE = 0,
    GP_ACTION_A = 1,
    GP_ACTION_B = 2,
    GP_ACTION_X = 3,
    GP_ACTION_Y = 4,
    GP_ACTION_LB = 5,
    GP_ACTION_RB = 6,
    GP_ACTION_LT = 7,
    GP_ACTION_RT = 8,
    GP_ACTION_START = 9,
    GP_ACTION_SELECT = 10,
    GP_ACTION_L3 = 11,
    GP_ACTION_R3 = 12,
    GP_ACTION_DPAD_UP = 13,
    GP_ACTION_DPAD_DOWN = 14,
    GP_ACTION_DPAD_LEFT = 15,
    GP_ACTION_DPAD_RIGHT = 16,
    GP_ACTION_LS_UP = 17,
    GP_ACTION_LS_DOWN = 18,
    GP_ACTION_LS_LEFT = 19,
    GP_ACTION_LS_RIGHT = 20,
    GP_ACTION_COUNT = 20,
};

struct gamepad_rule {
    int source_type; /* 0 = key, 1 = mouse button */
    int source_code; /* Linux evdev KEY_* / BTN_* code */
    int action;      /* enum gamepad_action */
};

struct dev_entry {
    int fd;
    char path[64];
    char name[128];
    bool keyboard;
    bool mouse;
    int active_target; /* -1 none, 0 keyboard, 1 mouse */
};

struct watch_entry {
    int fd;
    char path[64];
};

static struct dev_entry g_devs[MAX_DEVICES];
static int g_ndevs;
static struct watch_entry g_watches[MAX_WATCHERS];
static int g_nwatches;

static int g_kbd_fd = -1;
static int g_mouse_fd = -1;
static int g_gamepad_fd = -1;
static bool g_filter_system;
static bool g_gamepad_mode;
static bool g_allow_empty_devices;
static volatile sig_atomic_t g_quit;
static volatile sig_atomic_t g_got_signal;

static unsigned long g_key_down[NBITS(KEY_MAX)];
static unsigned long g_phys_key_down[NBITS(KEY_MAX)];
static unsigned long g_gamepad_key_down[NBITS(KEY_MAX)];
static bool g_action_state[GP_ACTION_COUNT + 1];
static bool g_overlay_action_state[GP_ACTION_COUNT + 1];
static unsigned long g_overlay_raw_down[NBITS(KEY_MAX)];
static bool g_overlay_stick_up, g_overlay_stick_down;
static bool g_overlay_stick_left, g_overlay_stick_right;
static int g_mouse_vx, g_mouse_vy;
static long g_mouse_acc_x, g_mouse_acc_y;
static long g_mouse_next_emit;
static struct gamepad_rule g_rules[MAX_GAMEPAD_RULES];
static int g_nrules;
static int g_left_x, g_left_y;
static int g_right_x, g_right_y;
static int g_hat_x, g_hat_y;
static int g_overlay_lx, g_overlay_ly, g_overlay_rx, g_overlay_ry;
static bool g_overlay_l_active, g_overlay_r_active;
static int g_rs_x_accum, g_rs_y_accum;
static bool g_rs_sent;
static long g_rs_release_at;
static char g_cmd_buf[1024];
static size_t g_cmd_len;
static bool g_vol_up_down;
static bool g_vol_down_down;

static void update_escape_chord(int code, int value);

static long now_ms(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (long)ts.tv_sec * 1000L + ts.tv_nsec / 1000000L;
}

static void on_signal(int sig)
{
    (void)sig;
    g_got_signal = 1;
    g_quit = 1;
}

static bool is_pointer_button(int code)
{
    return code >= BTN_MOUSE && code <= BTN_TASK;
}

static bool is_keyboard_keyset(const unsigned long *keys)
{
    static const int letters[] = {
        KEY_Q, KEY_W, KEY_E, KEY_R, KEY_T, KEY_Y, KEY_U, KEY_I, KEY_O, KEY_P,
        KEY_A, KEY_S, KEY_D, KEY_F, KEY_G, KEY_H, KEY_J, KEY_K, KEY_L,
        KEY_Z, KEY_X, KEY_C, KEY_V, KEY_B, KEY_N, KEY_M,
    };
    int count = 0;
    for (size_t i = 0; i < sizeof(letters) / sizeof(letters[0]); i++) {
        if (TEST_BIT(letters[i], keys))
            count++;
    }
    return count >= 20 && TEST_BIT(KEY_ENTER, keys);
}

static bool is_mouse_device(const unsigned long *relbits, const unsigned long *keys)
{
    return TEST_BIT(REL_X, relbits) && TEST_BIT(REL_Y, relbits)
            && TEST_BIT(BTN_LEFT, keys);
}

static bool is_system_key(int code)
{
    switch (code) {
    case KEY_HOME:
    case KEY_HOMEPAGE:
    case KEY_APPSELECT:
    case KEY_SEARCH:
#ifdef KEY_ASSISTANT
    case KEY_ASSISTANT:
#endif
        return true;
    default:
        return false;
    }
}

static bool path_known(const char *path)
{
    for (int i = 0; i < g_ndevs; i++) {
        if (strcmp(g_devs[i].path, path) == 0)
            return true;
    }
    for (int i = 0; i < g_nwatches; i++) {
        if (strcmp(g_watches[i].path, path) == 0)
            return true;
    }
    return false;
}

static int create_uinput(const char *name, bool keyboard)
{
    int fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) {
        LOGE("open /dev/uinput failed: %s", strerror(errno));
        return -1;
    }
    if (ioctl(fd, UI_SET_EVBIT, EV_SYN) < 0)
        goto fail;
    if (ioctl(fd, UI_SET_EVBIT, EV_KEY) < 0)
        goto fail;

    if (keyboard) {
        ioctl(fd, UI_SET_EVBIT, EV_LED);
        for (int code = 1; code <= KEY_MAX; code++)
            ioctl(fd, UI_SET_KEYBIT, code);
    } else {
        if (ioctl(fd, UI_SET_EVBIT, EV_REL) < 0)
            goto fail;
        static const int rels[] = {
            REL_X, REL_Y, REL_WHEEL, REL_HWHEEL,
#ifdef REL_WHEEL_HI_RES
            REL_WHEEL_HI_RES,
#endif
#ifdef REL_HWHEEL_HI_RES
            REL_HWHEEL_HI_RES,
#endif
            REL_MISC,
        };
        for (size_t i = 0; i < sizeof(rels) / sizeof(rels[0]); i++)
            ioctl(fd, UI_SET_RELBIT, rels[i]);
        for (int code = BTN_MOUSE; code <= BTN_TASK; code++)
            ioctl(fd, UI_SET_KEYBIT, code);
        for (int code = BTN_0; code <= BTN_9; code++)
            ioctl(fd, UI_SET_KEYBIT, code);
    }

    struct uinput_setup setup;
    memset(&setup, 0, sizeof(setup));
    strncpy(setup.name, name, UINPUT_MAX_NAME_SIZE - 1);
    setup.id.bustype = BUS_USB;
    setup.id.vendor = VIRTUAL_VENDOR;
    setup.id.product = keyboard ? VIRTUAL_PRODUCT_KBD : VIRTUAL_PRODUCT_MOUSE;
    setup.id.version = 1;

    if (ioctl(fd, UI_DEV_SETUP, &setup) < 0) {
        struct uinput_user_dev legacy;
        memset(&legacy, 0, sizeof(legacy));
        strncpy(legacy.name, name, UINPUT_MAX_NAME_SIZE - 1);
        legacy.id = setup.id;
        if (write(fd, &legacy, sizeof(legacy)) != (ssize_t)sizeof(legacy)) {
            LOGE("uinput setup failed: %s", strerror(errno));
            goto fail;
        }
    }
    if (ioctl(fd, UI_DEV_CREATE) < 0) {
        LOGE("uinput create failed: %s", strerror(errno));
        goto fail;
    }
    return fd;

fail:
    close(fd);
    return -1;
}

struct gamepad_axis_setup {
    int axis;
    int minimum;
    int maximum;
};

static int create_uinput_gamepad(void)
{
    int fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) {
        LOGE("open /dev/uinput failed: %s", strerror(errno));
        return -1;
    }
    if (ioctl(fd, UI_SET_EVBIT, EV_SYN) < 0
            || ioctl(fd, UI_SET_EVBIT, EV_KEY) < 0
            || ioctl(fd, UI_SET_EVBIT, EV_ABS) < 0)
        goto fail;

    static const int buttons[] = {
        BTN_SOUTH, BTN_EAST, BTN_NORTH, BTN_WEST,
        BTN_TL, BTN_TR, BTN_TL2, BTN_TR2,
        BTN_SELECT, BTN_START, BTN_MODE,
        BTN_THUMBL, BTN_THUMBR,
        BTN_DPAD_UP, BTN_DPAD_DOWN, BTN_DPAD_LEFT, BTN_DPAD_RIGHT,
    };
    for (size_t i = 0; i < sizeof(buttons) / sizeof(buttons[0]); i++)
        ioctl(fd, UI_SET_KEYBIT, buttons[i]);

    static const struct gamepad_axis_setup axes[] = {
        { ABS_X, -32768, 32767 },
        { ABS_Y, -32768, 32767 },
        { ABS_RX, -32768, 32767 },
        { ABS_RY, -32768, 32767 },
        { ABS_Z, 0, 255 },
        { ABS_RZ, 0, 255 },
        { ABS_HAT0X, -1, 1 },
        { ABS_HAT0Y, -1, 1 },
    };
    for (size_t i = 0; i < sizeof(axes) / sizeof(axes[0]); i++) {
        if (ioctl(fd, UI_SET_ABSBIT, axes[i].axis) < 0)
            goto fail;
        struct uinput_abs_setup abs_setup;
        memset(&abs_setup, 0, sizeof(abs_setup));
        abs_setup.code = (uint16_t)axes[i].axis;
        abs_setup.absinfo.minimum = axes[i].minimum;
        abs_setup.absinfo.maximum = axes[i].maximum;
        abs_setup.absinfo.fuzz = 0;
        abs_setup.absinfo.flat = 0;
        abs_setup.absinfo.resolution = 0;
        if (ioctl(fd, UI_ABS_SETUP, &abs_setup) < 0) {
            LOGE("uinput abs setup axis %d failed: %s", axes[i].axis, strerror(errno));
            goto fail;
        }
    }

    struct uinput_setup setup;
    memset(&setup, 0, sizeof(setup));
    strncpy(setup.name, VIRTUAL_NAME_GAMEPAD, UINPUT_MAX_NAME_SIZE - 1);
    setup.id.bustype = BUS_USB;
    setup.id.vendor = VIRTUAL_VENDOR;
    setup.id.product = VIRTUAL_PRODUCT_GAMEPAD;
    setup.id.version = 1;
    if (ioctl(fd, UI_DEV_SETUP, &setup) < 0) {
        LOGE("gamepad uinput setup failed: %s", strerror(errno));
        goto fail;
    }
    if (ioctl(fd, UI_DEV_CREATE) < 0) {
        LOGE("gamepad uinput create failed: %s", strerror(errno));
        goto fail;
    }
    return fd;

fail:
    close(fd);
    return -1;
}

static void emit_event(int fd, unsigned short type, unsigned short code, int value)
{
    if (fd < 0)
        return;
    struct input_event ev;
    memset(&ev, 0, sizeof(ev));
    gettimeofday(&ev.time, NULL);
    ev.type = type;
    ev.code = code;
    ev.value = value;
    ssize_t n;
    do {
        n = write(fd, &ev, sizeof(ev));
    } while (n < 0 && errno == EINTR);
}

static void emit_sync(int fd)
{
    emit_event(fd, EV_SYN, SYN_REPORT, 0);
}

static int clamp_value(long value, int minimum, int maximum)
{
    if (value < minimum)
        return minimum;
    if (value > maximum)
        return maximum;
    return (int)value;
}

static bool phys_key_was_down(int code)
{
    return code >= 0 && code <= KEY_MAX && TEST_BIT(code, g_phys_key_down);
}

static void set_phys_key(int code, bool down)
{
    if (code < 0 || code > KEY_MAX)
        return;
    if (down)
        g_phys_key_down[code / BITS_PER_LONG] |= 1UL << (code % BITS_PER_LONG);
    else
        g_phys_key_down[code / BITS_PER_LONG] &= ~(1UL << (code % BITS_PER_LONG));
}

static void gamepad_emit_button(int button, bool pressed)
{
    if (g_gamepad_fd < 0 || button < 0 || button > KEY_MAX)
        return;
    if (pressed)
        g_gamepad_key_down[button / BITS_PER_LONG] |= 1UL << (button % BITS_PER_LONG);
    else
        g_gamepad_key_down[button / BITS_PER_LONG] &= ~(1UL << (button % BITS_PER_LONG));
    emit_event(g_gamepad_fd, EV_KEY, (unsigned short)button, pressed ? 1 : 0);
}

static void gamepad_emit_trigger(int button, int axis, bool pressed)
{
    gamepad_emit_button(button, pressed);
    emit_event(g_gamepad_fd, EV_ABS, (unsigned short)axis, pressed ? 255 : 0);
}

static bool update_left_stick_axis(void)
{
    if (g_gamepad_fd < 0)
        return false;
    int vx, vy;
    if (g_overlay_l_active) {
        vx = clamp_value(g_overlay_lx, -32768, 32767);
        vy = clamp_value(g_overlay_ly, -32768, 32767);
    } else {
        int lx = (g_action_state[GP_ACTION_LS_RIGHT] ? 1 : 0)
                - (g_action_state[GP_ACTION_LS_LEFT] ? 1 : 0);
        int ly = (g_action_state[GP_ACTION_LS_DOWN] ? 1 : 0)
                - (g_action_state[GP_ACTION_LS_UP] ? 1 : 0);
        vx = lx * GAMEPAD_STICK_FULL;
        vy = ly * GAMEPAD_STICK_FULL;
    }
    if (vx == g_left_x && vy == g_left_y)
        return false;
    g_left_x = vx;
    g_left_y = vy;
    emit_event(g_gamepad_fd, EV_ABS, ABS_X, vx);
    emit_event(g_gamepad_fd, EV_ABS, ABS_Y, vy);
    return true;
}

/* Applies the currently held physical sources and overlay buttons to all
 * mapped gamepad actions. */
static void apply_gamepad_actions(void)
{
    if (g_gamepad_fd < 0)
        return;
    bool next[GP_ACTION_COUNT + 1];
    memset(next, 0, sizeof(next));
    for (int action = 1; action <= GP_ACTION_COUNT; action++)
        next[action] = g_overlay_action_state[action];
    for (int i = 0; i < g_nrules; i++) {
        const struct gamepad_rule *rule = &g_rules[i];
        if (rule->action <= GP_ACTION_NONE || rule->action > GP_ACTION_COUNT)
            continue;
        if (rule->source_code < 0 || rule->source_code > KEY_MAX)
            continue;
        if (TEST_BIT(rule->source_code, g_phys_key_down))
            next[rule->action] = true;
    }

    bool dirty = false;
    for (int action = 1; action <= GP_ACTION_COUNT; action++) {
        if (next[action] == g_action_state[action])
            continue;
        bool pressed = next[action];
        g_action_state[action] = pressed;
        switch (action) {
        case GP_ACTION_A:      gamepad_emit_button(BTN_SOUTH, pressed); dirty = true; break;
        case GP_ACTION_B:      gamepad_emit_button(BTN_EAST, pressed); dirty = true; break;
        case GP_ACTION_X:      gamepad_emit_button(BTN_NORTH, pressed); dirty = true; break;
        case GP_ACTION_Y:      gamepad_emit_button(BTN_WEST, pressed); dirty = true; break;
        case GP_ACTION_LB:     gamepad_emit_button(BTN_TL, pressed); dirty = true; break;
        case GP_ACTION_RB:     gamepad_emit_button(BTN_TR, pressed); dirty = true; break;
        case GP_ACTION_LT:     gamepad_emit_trigger(BTN_TL2, ABS_Z, pressed); dirty = true; break;
        case GP_ACTION_RT:     gamepad_emit_trigger(BTN_TR2, ABS_RZ, pressed); dirty = true; break;
        case GP_ACTION_START:  gamepad_emit_button(BTN_START, pressed); dirty = true; break;
        case GP_ACTION_SELECT: gamepad_emit_button(BTN_SELECT, pressed); dirty = true; break;
        case GP_ACTION_L3:     gamepad_emit_button(BTN_THUMBL, pressed); dirty = true; break;
        case GP_ACTION_R3:     gamepad_emit_button(BTN_THUMBR, pressed); dirty = true; break;
        default:
            break; /* D-pad and left stick axes are emitted together below. */
        }
    }

    int hat_x = (g_action_state[GP_ACTION_DPAD_RIGHT] ? 1 : 0)
            - (g_action_state[GP_ACTION_DPAD_LEFT] ? 1 : 0);
    int hat_y = (g_action_state[GP_ACTION_DPAD_DOWN] ? 1 : 0)
            - (g_action_state[GP_ACTION_DPAD_UP] ? 1 : 0);
    if (hat_x != g_hat_x || hat_y != g_hat_y) {
        g_hat_x = hat_x;
        g_hat_y = hat_y;
        emit_event(g_gamepad_fd, EV_ABS, ABS_HAT0X, hat_x);
        emit_event(g_gamepad_fd, EV_ABS, ABS_HAT0Y, hat_y);
        dirty = true;
    }
    if (update_left_stick_axis())
        dirty = true;
    if (dirty)
        emit_sync(g_gamepad_fd);
}

static int action_to_keyboard_code(int action)
{
    switch (action) {
    case GP_ACTION_A: return KEY_SPACE;
    case GP_ACTION_B: return KEY_LEFTSHIFT;
    case GP_ACTION_X: return BTN_LEFT;
    case GP_ACTION_Y: return KEY_F;
    case GP_ACTION_LB: return KEY_R;
    case GP_ACTION_RB: return KEY_E;
    case GP_ACTION_LT: return KEY_LEFTCTRL;
    case GP_ACTION_RT: return KEY_Q;
    case GP_ACTION_START: return KEY_ESC;
    case GP_ACTION_SELECT: return KEY_TAB;
    case GP_ACTION_L3: return KEY_C;
    case GP_ACTION_R3: return BTN_MIDDLE;
    case GP_ACTION_DPAD_UP: return KEY_1;
    case GP_ACTION_DPAD_DOWN: return KEY_3;
    case GP_ACTION_DPAD_LEFT: return KEY_4;
    case GP_ACTION_DPAD_RIGHT: return KEY_2;
    case GP_ACTION_LS_UP: return KEY_W;
    case GP_ACTION_LS_DOWN: return KEY_S;
    case GP_ACTION_LS_LEFT: return KEY_A;
    case GP_ACTION_LS_RIGHT: return KEY_D;
    default: return -1;
    }
}

static bool overlay_action_is_ls_stick(int action)
{
    switch (action) {
    case GP_ACTION_LS_UP: return g_overlay_stick_up;
    case GP_ACTION_LS_DOWN: return g_overlay_stick_down;
    case GP_ACTION_LS_LEFT: return g_overlay_stick_left;
    case GP_ACTION_LS_RIGHT: return g_overlay_stick_right;
    default: return false;
    }
}

static void emit_overlay_raw_key(int code, bool pressed)
{
    if (code < 0 || code > KEY_MAX || (code >= 0 && code <= KEY_MAX
            && TEST_BIT(code, g_overlay_raw_down) == pressed))
        return;
    int fd = is_pointer_button(code) ? g_mouse_fd : g_kbd_fd;
    if (fd < 0)
        return;
    if (pressed)
        g_overlay_raw_down[code / BITS_PER_LONG] |= 1UL << (code % BITS_PER_LONG);
    else
        g_overlay_raw_down[code / BITS_PER_LONG] &= ~(1UL << (code % BITS_PER_LONG));
    emit_event(fd, EV_KEY, (unsigned short)code, pressed ? 1 : 0);
    emit_sync(fd);
}

static void refresh_overlay_raw_code(int code)
{
    if (code < 0)
        return;
    bool active = false;
    for (int action = 1; action <= GP_ACTION_COUNT; action++) {
        if (!g_overlay_action_state[action] && !overlay_action_is_ls_stick(action))
            continue;
        if (action_to_keyboard_code(action) == code) {
            active = true;
            break;
        }
    }
    emit_overlay_raw_key(code, active);
}

static void release_overlay_raw_keys(void)
{
    for (int code = 0; code <= KEY_MAX; code++) {
        if (!TEST_BIT(code, g_overlay_raw_down))
            continue;
        int fd = is_pointer_button(code) ? g_mouse_fd : g_kbd_fd;
        emit_event(fd, EV_KEY, (unsigned short)code, 0);
        emit_sync(fd);
    }
    memset(g_overlay_raw_down, 0, sizeof(g_overlay_raw_down));
    memset(g_overlay_action_state, 0, sizeof(g_overlay_action_state));
    g_overlay_stick_up = g_overlay_stick_down = false;
    g_overlay_stick_left = g_overlay_stick_right = false;
    g_mouse_vx = g_mouse_vy = 0;
    g_mouse_acc_x = g_mouse_acc_y = 0;
    g_mouse_next_emit = 0;
}

static void apply_overlay_action(int action, bool pressed)
{
    if (action <= GP_ACTION_NONE || action > GP_ACTION_COUNT)
        return;
    if (g_overlay_action_state[action] == pressed)
        return;
    g_overlay_action_state[action] = pressed;
    if (g_gamepad_mode)
        apply_gamepad_actions();
    else
        refresh_overlay_raw_code(action_to_keyboard_code(action));
}

static void emit_overlay_mouse_motion(long now)
{
    if (g_gamepad_mode || g_mouse_fd < 0)
        return;
    if (g_mouse_vx == 0 && g_mouse_vy == 0)
        return;
    if (g_mouse_next_emit == 0)
        g_mouse_next_emit = now;
    if (now < g_mouse_next_emit)
        return;
    g_mouse_next_emit = now + 16;
    g_mouse_acc_x += (long)g_mouse_vx * 12;
    g_mouse_acc_y += (long)g_mouse_vy * 12;
    int dx = (int)(g_mouse_acc_x / 32768);
    int dy = (int)(g_mouse_acc_y / 32768);
    g_mouse_acc_x -= (long)dx * 32768;
    g_mouse_acc_y -= (long)dy * 32768;
    if (dx == 0 && dy == 0)
        return;
    emit_event(g_mouse_fd, EV_REL, REL_X, dx);
    emit_event(g_mouse_fd, EV_REL, REL_Y, dy);
    emit_sync(g_mouse_fd);
}

static void apply_overlay_sticks(int lx, int ly, int rx, int ry)
{
    lx = clamp_value(lx, -32768, 32767);
    ly = clamp_value(ly, -32768, 32767);
    rx = clamp_value(rx, -32768, 32767);
    ry = clamp_value(ry, -32768, 32767);

    if (!g_gamepad_mode) {
        const int deadzone = 11500;
        bool up = ly < -deadzone, down = ly > deadzone;
        bool left = lx < -deadzone, right = lx > deadzone;
        if (up != g_overlay_stick_up) {
            g_overlay_stick_up = up;
            refresh_overlay_raw_code(KEY_W);
        }
        if (down != g_overlay_stick_down) {
            g_overlay_stick_down = down;
            refresh_overlay_raw_code(KEY_S);
        }
        if (left != g_overlay_stick_left) {
            g_overlay_stick_left = left;
            refresh_overlay_raw_code(KEY_A);
        }
        if (right != g_overlay_stick_right) {
            g_overlay_stick_right = right;
            refresh_overlay_raw_code(KEY_D);
        }
        g_mouse_vx = rx;
        g_mouse_vy = ry;
        if (rx == 0 && ry == 0) {
            g_mouse_acc_x = 0;
            g_mouse_acc_y = 0;
            g_mouse_next_emit = 0;
        } else {
            g_mouse_next_emit = 0;
        }
        return;
    }
    if (g_gamepad_fd < 0)
        return;
    g_overlay_lx = lx;
    g_overlay_ly = ly;
    g_overlay_l_active = lx != 0 || ly != 0;
    g_overlay_rx = rx;
    g_overlay_ry = ry;
    g_overlay_r_active = rx != 0 || ry != 0;

    bool dirty = false;
    if (update_left_stick_axis())
        dirty = true;
    if (g_overlay_r_active) {
        g_rs_sent = false;
        g_rs_x_accum = 0;
        g_rs_y_accum = 0;
        if (rx != g_right_x || ry != g_right_y) {
            g_right_x = rx;
            g_right_y = ry;
            emit_event(g_gamepad_fd, EV_ABS, ABS_RX, rx);
            emit_event(g_gamepad_fd, EV_ABS, ABS_RY, ry);
            dirty = true;
        }
    } else {
        g_rs_sent = false;
        g_rs_x_accum = 0;
        g_rs_y_accum = 0;
        if (g_right_x != 0 || g_right_y != 0) {
            g_right_x = 0;
            g_right_y = 0;
            emit_event(g_gamepad_fd, EV_ABS, ABS_RX, 0);
            emit_event(g_gamepad_fd, EV_ABS, ABS_RY, 0);
            dirty = true;
        }
    }
    if (dirty)
        emit_sync(g_gamepad_fd);
}

static void handle_stdin_line(const char *line)
{
    int action, pressed;
    int lx, ly, rx, ry;
    if (sscanf(line, "O %d %d", &action, &pressed) == 2) {
        apply_overlay_action(action, pressed != 0);
    } else if (sscanf(line, "S %d %d %d %d", &lx, &ly, &rx, &ry) == 4) {
        apply_overlay_sticks(lx, ly, rx, ry);
    }
    /* H and unknown lines are heartbeat only. */
}

static void feed_stdin_bytes(const char *data, size_t length)
{
    for (size_t i = 0; i < length; i++) {
        unsigned char c = (unsigned char)data[i];
        if (c == '\n') {
            g_cmd_buf[g_cmd_len] = '\0';
            if (g_cmd_len > 0)
                handle_stdin_line(g_cmd_buf);
            g_cmd_len = 0;
        } else if (c == 0x01) {
            /* Accept the old single-byte heartbeat as a no-op. */
        } else if (c != '\r') {
            if (g_cmd_len + 1 < sizeof(g_cmd_buf))
                g_cmd_buf[g_cmd_len++] = (char)c;
            else
                g_cmd_len = 0;
        }
    }
}

static void add_gamepad_rule(int source_type, int source_code, int action)
{
    if (g_nrules >= MAX_GAMEPAD_RULES)
        return;
    if (source_code < 0 || source_code > KEY_MAX)
        return;
    if (action <= GP_ACTION_NONE || action > GP_ACTION_COUNT)
        return;
    /* Avoid exact duplicates; multiple different actions for one source are
     * intentionally allowed (single key -> several gamepad buttons). */
    for (int i = 0; i < g_nrules; i++) {
        if (g_rules[i].source_type == source_type
                && g_rules[i].source_code == source_code
                && g_rules[i].action == action)
            return;
    }
    g_rules[g_nrules].source_type = source_type;
    g_rules[g_nrules].source_code = source_code;
    g_rules[g_nrules].action = action;
    g_nrules++;
}

static void install_default_gamepad_mapping(void)
{
    g_nrules = 0;
    add_gamepad_rule(0, KEY_W, GP_ACTION_LS_UP);
    add_gamepad_rule(0, KEY_S, GP_ACTION_LS_DOWN);
    add_gamepad_rule(0, KEY_A, GP_ACTION_LS_LEFT);
    add_gamepad_rule(0, KEY_D, GP_ACTION_LS_RIGHT);
    add_gamepad_rule(0, KEY_SPACE, GP_ACTION_A);
    add_gamepad_rule(0, KEY_J, GP_ACTION_X);
    add_gamepad_rule(1, BTN_LEFT, GP_ACTION_X);
    add_gamepad_rule(0, KEY_LEFTSHIFT, GP_ACTION_B);
    add_gamepad_rule(0, KEY_RIGHTSHIFT, GP_ACTION_B);
    add_gamepad_rule(1, BTN_RIGHT, GP_ACTION_B);
    add_gamepad_rule(0, KEY_F, GP_ACTION_Y);
    add_gamepad_rule(0, KEY_E, GP_ACTION_RB);
    add_gamepad_rule(0, KEY_Q, GP_ACTION_RT);
    add_gamepad_rule(0, KEY_1, GP_ACTION_DPAD_UP);
    add_gamepad_rule(0, KEY_2, GP_ACTION_DPAD_RIGHT);
    add_gamepad_rule(0, KEY_3, GP_ACTION_DPAD_DOWN);
    add_gamepad_rule(0, KEY_4, GP_ACTION_DPAD_LEFT);
    add_gamepad_rule(0, KEY_ESC, GP_ACTION_START);
    add_gamepad_rule(0, KEY_TAB, GP_ACTION_SELECT);
    add_gamepad_rule(1, BTN_MIDDLE, GP_ACTION_R3);
}

static int load_gamepad_mapping(const char *path)
{
    FILE *file = fopen(path, "r");
    if (!file)
        return 0;
    int saved_count = g_nrules;
    struct gamepad_rule old[MAX_GAMEPAD_RULES];
    memcpy(old, g_rules, sizeof(g_rules));
    g_nrules = 0;
    bool saw_header = false;
    char line[128];
    while (fgets(line, sizeof(line), file) != NULL) {
        if (line[0] == '#' || line[0] == '\n')
            continue;
        int version = 0;
        if (sscanf(line, "version %d", &version) == 1 && version == 1) {
            saw_header = true;
            continue;
        }
        char kind[16];
        int code = -1;
        int action = -1;
        if (sscanf(line, "%15s %d %d", kind, &code, &action) != 3)
            continue;
        int source_type;
        if (strcmp(kind, "key") == 0)
            source_type = 0;
        else if (strcmp(kind, "mouse") == 0)
            source_type = 1;
        else
            continue;
        add_gamepad_rule(source_type, code, action);
    }
    fclose(file);
    if (!saw_header && g_nrules == 0) {
        memcpy(g_rules, old, sizeof(g_rules));
        g_nrules = saved_count;
        return 0;
    }
    LOGI("loaded %d custom gamepad mapping rules from %s", g_nrules, path);
    return 1;
}

static void gamepad_flush_mouse(void)
{
    if (g_gamepad_fd < 0 || g_overlay_r_active)
        return;
    if (g_rs_x_accum == 0 && g_rs_y_accum == 0)
        return;
    long rx = (long)g_rs_x_accum * GAMEPAD_LOOK_SCALE;
    long ry = (long)g_rs_y_accum * GAMEPAD_LOOK_SCALE;
    g_rs_x_accum = 0;
    g_rs_y_accum = 0;
    int vx = clamp_value(rx, -32768, 32767);
    int vy = clamp_value(ry, -32768, 32767);
    g_right_x = vx;
    g_right_y = vy;
    emit_event(g_gamepad_fd, EV_ABS, ABS_RX, vx);
    emit_event(g_gamepad_fd, EV_ABS, ABS_RY, vy);
    emit_sync(g_gamepad_fd);
    g_rs_sent = true;
    g_rs_release_at = now_ms() + GAMEPAD_LOOK_RECENTER_MS;
}

static void gamepad_release_right_stick(long now)
{
    if (g_gamepad_fd < 0 || g_overlay_r_active || !g_rs_sent || now < g_rs_release_at)
        return;
    g_right_x = 0;
    g_right_y = 0;
    emit_event(g_gamepad_fd, EV_ABS, ABS_RX, 0);
    emit_event(g_gamepad_fd, EV_ABS, ABS_RY, 0);
    emit_sync(g_gamepad_fd);
    g_rs_sent = false;
}

static void release_gamepad_all(void)
{
    if (g_gamepad_fd < 0)
        return;
    for (int code = 0; code <= KEY_MAX; code++) {
        if (TEST_BIT(code, g_gamepad_key_down))
            emit_event(g_gamepad_fd, EV_KEY, (unsigned short)code, 0);
    }
    emit_event(g_gamepad_fd, EV_ABS, ABS_X, 0);
    emit_event(g_gamepad_fd, EV_ABS, ABS_Y, 0);
    emit_event(g_gamepad_fd, EV_ABS, ABS_RX, 0);
    emit_event(g_gamepad_fd, EV_ABS, ABS_RY, 0);
    emit_event(g_gamepad_fd, EV_ABS, ABS_Z, 0);
    emit_event(g_gamepad_fd, EV_ABS, ABS_RZ, 0);
    emit_event(g_gamepad_fd, EV_ABS, ABS_HAT0X, 0);
    emit_event(g_gamepad_fd, EV_ABS, ABS_HAT0Y, 0);
    emit_sync(g_gamepad_fd);
    memset(g_gamepad_key_down, 0, sizeof(g_gamepad_key_down));
    memset(g_phys_key_down, 0, sizeof(g_phys_key_down));
    memset(g_action_state, 0, sizeof(g_action_state));
    memset(g_overlay_action_state, 0, sizeof(g_overlay_action_state));
    g_left_x = g_left_y = 0;
    g_right_x = g_right_y = 0;
    g_hat_x = g_hat_y = 0;
    g_overlay_lx = g_overlay_ly = 0;
    g_overlay_rx = g_overlay_ry = 0;
    g_overlay_l_active = false;
    g_overlay_r_active = false;
    g_rs_x_accum = g_rs_y_accum = 0;
    g_rs_sent = false;
    release_overlay_raw_keys();
}

static void handle_gamepad_event(const struct input_event *ev)
{
    if (g_gamepad_fd < 0)
        return;
    if (ev->type == EV_KEY) {
        update_escape_chord(ev->code, ev->value);
        if (g_filter_system && is_system_key(ev->code))
            return;
        if (ev->value == 2)
            return; /* auto-repeat: the gamepad action stays held */
        int code = ev->code;
        if (code < 0 || code > KEY_MAX)
            return;
        bool pressed = ev->value != 0;
        if (phys_key_was_down(code) == pressed)
            return;
        set_phys_key(code, pressed);
        apply_gamepad_actions();
        return;
    }
    if (ev->type == EV_REL) {
        if (ev->code == REL_X)
            g_rs_x_accum += ev->value;
        else if (ev->code == REL_Y)
            g_rs_y_accum += ev->value;
        return;
    }
    if (ev->type == EV_SYN && ev->code == SYN_REPORT)
        gamepad_flush_mouse();
}

static void update_key_down(int code, int value)
{
    if (code < 0 || code > KEY_MAX)
        return;
    if (value != 0)
        g_key_down[code / BITS_PER_LONG] |= 1UL << (code % BITS_PER_LONG);
    else
        g_key_down[code / BITS_PER_LONG] &= ~(1UL << (code % BITS_PER_LONG));
}

static void release_all_keys(void)
{
    if (g_gamepad_mode) {
        release_gamepad_all();
        return;
    }
    for (int code = 0; code <= KEY_MAX; code++) {
        if (!TEST_BIT(code, g_key_down))
            continue;
        int fd = is_pointer_button(code) ? g_mouse_fd : g_kbd_fd;
        emit_event(fd, EV_KEY, (unsigned short)code, 0);
        emit_sync(fd);
    }
    memset(g_key_down, 0, sizeof(g_key_down));
    release_overlay_raw_keys();
}

static void update_escape_chord(int code, int value)
{
    if (code == KEY_VOLUMEUP)
        g_vol_up_down = value != 0;
    else if (code == KEY_VOLUMEDOWN)
        g_vol_down_down = value != 0;
    if (g_vol_up_down && g_vol_down_down)
        g_quit = 1;
}

static void remove_dev(int index)
{
    if (index < 0 || index >= g_ndevs)
        return;
    close(g_devs[index].fd);
    g_devs[index] = g_devs[g_ndevs - 1];
    g_ndevs--;
    release_all_keys();
}

static void remove_watch(int index)
{
    if (index < 0 || index >= g_nwatches)
        return;
    close(g_watches[index].fd);
    g_watches[index] = g_watches[g_nwatches - 1];
    g_nwatches--;
}

static void scan_devices(void)
{
    DIR *dir = opendir("/dev/input");
    if (!dir)
        return;
    struct dirent *ent;
    while ((ent = readdir(dir)) != NULL) {
        if (strncmp(ent->d_name, "event", 5) != 0)
            continue;
        char path[64];
        snprintf(path, sizeof(path), "/dev/input/%.48s", ent->d_name);
        if (path_known(path))
            continue;

        int fd = open(path, O_RDWR | O_NONBLOCK | O_CLOEXEC);
        if (fd < 0)
            continue;

        char name[256] = {0};
        if (ioctl(fd, EVIOCGNAME(sizeof(name) - 1), name) <= 0 || name[0] == '\0') {
            close(fd);
            continue;
        }
        if (strstr(name, "DirectInput Virtual") != NULL) {
            close(fd);
            continue;
        }
        struct input_id id;
        memset(&id, 0, sizeof(id));
        if (ioctl(fd, EVIOCGID, &id) == 0 && id.vendor == VIRTUAL_VENDOR
                && (id.product == VIRTUAL_PRODUCT_KBD
                    || id.product == VIRTUAL_PRODUCT_MOUSE
                    || id.product == VIRTUAL_PRODUCT_GAMEPAD)) {
            close(fd);
            continue;
        }

        unsigned long evbits[NBITS(EV_MAX)];
        unsigned long keys[NBITS(KEY_MAX)];
        unsigned long relbits[NBITS(REL_MAX)];
        memset(evbits, 0, sizeof(evbits));
        memset(keys, 0, sizeof(keys));
        memset(relbits, 0, sizeof(relbits));
        if (ioctl(fd, EVIOCGBIT(0, sizeof(evbits)), evbits) < 0
                || !TEST_BIT(EV_KEY, evbits)) {
            close(fd);
            continue;
        }
        ioctl(fd, EVIOCGBIT(EV_KEY, sizeof(keys)), keys);
        if (TEST_BIT(EV_REL, evbits))
            ioctl(fd, EVIOCGBIT(EV_REL, sizeof(relbits)), relbits);

        bool keyboard = is_keyboard_keyset(keys);
        bool mouse = is_mouse_device(relbits, keys);
        bool has_volume = TEST_BIT(KEY_VOLUMEUP, keys)
                || TEST_BIT(KEY_VOLUMEDOWN, keys);

        if (!keyboard && !mouse) {
            if (has_volume && g_nwatches < MAX_WATCHERS) {
                struct watch_entry *w = &g_watches[g_nwatches++];
                w->fd = fd;
                strncpy(w->path, path, sizeof(w->path) - 1);
                w->path[sizeof(w->path) - 1] = '\0';
                LOGI("watching volume keys on %s (%s)", path, name);
            } else {
                close(fd);
            }
            continue;
        }

        if (g_ndevs >= MAX_DEVICES) {
            close(fd);
            continue;
        }
        if (ioctl(fd, EVIOCGRAB, (int)1) < 0) {
            LOGI("EVIOCGRAB failed on %s (%s): %s", path, name, strerror(errno));
            /* Still watch its volume keys if it has them. */
            if (has_volume && g_nwatches < MAX_WATCHERS) {
                struct watch_entry *w = &g_watches[g_nwatches++];
                w->fd = fd;
                strncpy(w->path, path, sizeof(w->path) - 1);
                w->path[sizeof(w->path) - 1] = '\0';
            } else {
                close(fd);
            }
            continue;
        }

        struct dev_entry *d = &g_devs[g_ndevs++];
        d->fd = fd;
        strncpy(d->path, path, sizeof(d->path) - 1);
        d->path[sizeof(d->path) - 1] = '\0';
        strncpy(d->name, name, sizeof(d->name) - 1);
        d->name[sizeof(d->name) - 1] = '\0';
        d->keyboard = keyboard;
        d->mouse = mouse;
        d->active_target = keyboard ? 0 : 1;
        LOGI("grabbed %s (%s) keyboard=%d mouse=%d", path, name, keyboard, mouse);
    }
    closedir(dir);
}

static void handle_device_event(struct dev_entry *d, const struct input_event *ev)
{
    if (g_gamepad_mode) {
        handle_gamepad_event(ev);
        return;
    }
    if (ev->type == EV_KEY) {
        update_escape_chord(ev->code, ev->value);
        if (g_filter_system && is_system_key(ev->code))
            return;
    } else if (ev->type == EV_LED || ev->type == EV_ABS) {
        return;
    }

    int target;
    if (d->keyboard && d->mouse) {
        if (ev->type == EV_REL)
            target = 1;
        else if (ev->type == EV_KEY && is_pointer_button(ev->code))
            target = 1;
        else if (ev->type == EV_SYN && d->active_target >= 0)
            target = d->active_target;
        else
            target = 0;
    } else {
        target = d->mouse ? 1 : 0;
    }
    if (ev->type != EV_SYN)
        d->active_target = target;

    int out_fd = target == 1 ? g_mouse_fd : g_kbd_fd;
    if (out_fd < 0)
        return;
    if (ev->type == EV_KEY)
        update_key_down(ev->code, ev->value);
    emit_event(out_fd, ev->type, ev->code, ev->value);
}

static bool read_events_from_fd(int fd, struct dev_entry *dev)
{
    for (int batch = 0; batch < EVENT_BATCH; batch++) {
        struct input_event evs[16];
        ssize_t n = read(fd, evs, sizeof(evs));
        if (n < 0) {
            if (errno == EAGAIN || errno == EWOULDBLOCK)
                return true;
            if (errno == EINTR)
                continue;
            return false;
        }
        if (n == 0)
            return false;
        size_t count = (size_t)n / sizeof(struct input_event);
        for (size_t i = 0; i < count; i++) {
            if (dev != NULL)
                handle_device_event(dev, &evs[i]);
            else if (evs[i].type == EV_KEY)
                update_escape_chord(evs[i].code, evs[i].value);
        }
    }
    return true;
}

static void teardown(void)
{
    release_all_keys();
    for (int i = 0; i < g_ndevs; i++) {
        ioctl(g_devs[i].fd, EVIOCGRAB, (int)0);
        close(g_devs[i].fd);
    }
    g_ndevs = 0;
    for (int i = 0; i < g_nwatches; i++)
        close(g_watches[i].fd);
    g_nwatches = 0;
    if (g_kbd_fd >= 0) {
        ioctl(g_kbd_fd, UI_DEV_DESTROY);
        close(g_kbd_fd);
        g_kbd_fd = -1;
    }
    if (g_mouse_fd >= 0) {
        ioctl(g_mouse_fd, UI_DEV_DESTROY);
        close(g_mouse_fd);
        g_mouse_fd = -1;
    }
    if (g_gamepad_fd >= 0) {
        ioctl(g_gamepad_fd, UI_DEV_DESTROY);
        close(g_gamepad_fd);
        g_gamepad_fd = -1;
    }
}

int main(int argc, char **argv)
{
    const char *mapping_path = NULL;
    for (int i = 1; i < argc; i++) {
        if (strcmp(argv[i], "--filter-system") == 0)
            g_filter_system = true;
        else if (strcmp(argv[i], "--gamepad") == 0)
            g_gamepad_mode = true;
        else if (strcmp(argv[i], "--overlay") == 0)
            g_allow_empty_devices = true;
        else if (strcmp(argv[i], "--mapping") == 0 && i + 1 < argc)
            mapping_path = argv[++i];
        /* dinput_token=... is only for the app's last-resort pkill. */
    }

    if (g_gamepad_mode) {
        int loaded = 0;
        if (mapping_path != NULL)
            loaded = load_gamepad_mapping(mapping_path);
        if (!loaded)
            install_default_gamepad_mapping();
    }

    signal(SIGINT, on_signal);
    signal(SIGTERM, on_signal);
    signal(SIGHUP, on_signal);
    signal(SIGPIPE, SIG_IGN);

    int flags = fcntl(STDIN_FILENO, F_GETFL, 0);
    if (flags >= 0)
        fcntl(STDIN_FILENO, F_SETFL, flags | O_NONBLOCK);

    if (g_gamepad_mode) {
        g_gamepad_fd = create_uinput_gamepad();
        if (g_gamepad_fd < 0) {
            printf("ERROR uinput\n");
            fflush(stdout);
            teardown();
            return 1;
        }
    } else {
        g_kbd_fd = create_uinput(VIRTUAL_NAME_KBD, true);
        g_mouse_fd = create_uinput(VIRTUAL_NAME_MOUSE, false);
        if (g_kbd_fd < 0 || g_mouse_fd < 0) {
            printf("ERROR uinput\n");
            fflush(stdout);
            teardown();
            return 1;
        }
    }
    /* Give Android's InputReader a moment to open the new virtual nodes
     * before the app announces READY. */
    usleep(150 * 1000);

    scan_devices();
    if (g_ndevs == 0 && !g_gamepad_mode && !g_allow_empty_devices) {
        printf("ERROR no_devices\n");
        fflush(stdout);
        teardown();
        return 1;
    }
    printf("READY %d\n", g_ndevs);
    fflush(stdout);

    long last_heartbeat = now_ms();
    long last_scan = now_ms();
    const char *reason = "peer_gone";

    while (!g_quit) {
        struct pollfd pfds[MAX_DEVICES + MAX_WATCHERS + 1];
        int kinds[MAX_DEVICES + MAX_WATCHERS + 1];
        int nfds = 0;
        pfds[nfds].fd = STDIN_FILENO;
        pfds[nfds].events = POLLIN;
        kinds[nfds++] = 0;
        for (int i = 0; i < g_ndevs; i++) {
            pfds[nfds].fd = g_devs[i].fd;
            pfds[nfds].events = POLLIN;
            kinds[nfds++] = 1 + i;
        }
        for (int i = 0; i < g_nwatches; i++) {
            pfds[nfds].fd = g_watches[i].fd;
            pfds[nfds].events = POLLIN;
            kinds[nfds++] = 100 + i;
        }

        int timeout = POLL_SLICE_MS;
        if (g_gamepad_mode && g_rs_sent) {
            long remaining = g_rs_release_at - now_ms();
            if (remaining < 0)
                remaining = 0;
            if (remaining < timeout)
                timeout = (int)remaining;
        }
        if (!g_gamepad_mode && (g_mouse_vx != 0 || g_mouse_vy != 0)) {
            long now = now_ms();
            long remaining = g_mouse_next_emit == 0 ? 0 : g_mouse_next_emit - now;
            if (remaining < 0)
                remaining = 0;
            if (remaining < timeout)
                timeout = (int)remaining;
        }
        int ready = poll(pfds, (nfds_t)nfds, timeout);
        if (ready < 0) {
            if (errno == EINTR)
                continue;
            reason = "poll_error";
            break;
        }
        if (ready > 0) {
            if (pfds[0].revents & (POLLHUP | POLLERR | POLLNVAL)) {
                reason = "peer_gone";
                break;
            }
            if (pfds[0].revents & POLLIN) {
                char scratch[64];
                for (;;) {
                    ssize_t n = read(STDIN_FILENO, scratch, sizeof(scratch));
                    if (n > 0) {
                        last_heartbeat = now_ms();
                        feed_stdin_bytes(scratch, (size_t)n);
                    } else if (n == 0) {
                        reason = "peer_gone";
                        g_quit = 1;
                        break;
                    } else if (errno == EAGAIN || errno == EWOULDBLOCK) {
                        break;
                    } else if (errno == EINTR) {
                        continue;
                    } else {
                        reason = "peer_gone";
                        g_quit = 1;
                        break;
                    }
                }
            }
            /* Process device events in reverse order because removing swaps. */
            for (int idx = nfds - 1; idx >= 1 && !g_quit; idx--) {
                if (!(pfds[idx].revents & (POLLIN | POLLHUP | POLLERR | POLLNVAL)))
                    continue;
                int kind = kinds[idx];
                if (kind >= 1 && kind < 100) {
                    int dev_idx = kind - 1;
                    if (dev_idx >= g_ndevs)
                        continue;
                    if (!read_events_from_fd(g_devs[dev_idx].fd, &g_devs[dev_idx]))
                        remove_dev(dev_idx);
                } else if (kind >= 100) {
                    int watch_idx = kind - 100;
                    if (watch_idx >= g_nwatches)
                        continue;
                    if (!read_events_from_fd(g_watches[watch_idx].fd, NULL))
                        remove_watch(watch_idx);
                }
            }
        }

        if (g_quit) {
            if (g_vol_up_down && g_vol_down_down)
                reason = "emergency";
            else if (g_got_signal)
                reason = "signal";
            /* Otherwise peer_gone was already set by the stdin handler. */
            break;
        }
        long now = now_ms();
        if (g_gamepad_mode)
            gamepad_release_right_stick(now);
        else
            emit_overlay_mouse_motion(now);
        if (now - last_heartbeat > HEARTBEAT_TIMEOUT_MS) {
            reason = "stalled";
            break;
        }
        if (now - last_scan >= RESCAN_INTERVAL_MS) {
            last_scan = now;
            scan_devices();
            if (!g_gamepad_mode && !g_allow_empty_devices
                    && g_ndevs == 0 && g_nwatches == 0) {
                reason = "no_devices";
                break;
            }
        }
    }

    printf("BYE %s\n", reason);
    fflush(stdout);
    teardown();
    return 0;
}
