// SPDX-License-Identifier: GPL-3.0-or-later

// The app's end of the display link (kernel/display_link.h): the panel's pictures arrive as
// AHardwareBuffers the GPU drew into, and each becomes the buffer of a layer over the panel's
// view (a child of its surface), which SurfaceFlinger composes or scans out as it is. Nothing
// is copied: not into this process, not into a bitmap.
//
// Java (DisplayLink) says what the layer lies on and where; a thread here serves the link.
#include <android/hardware_buffer.h>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <android/surface_control.h>
#include <dlfcn.h>
#include <errno.h>
#include <jni.h>
#include <poll.h>
#include <pthread.h>
#include <stddef.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>

#include "../../kernel/display_link.h"
#include "frame_pacing.h"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "iDroid", __VA_ARGS__)

enum { kBuffers = 16 };
struct Buffer {
  uint64_t id;
  AHardwareBuffer* buffer;
  uint32_t width, height;
};

// The layer, held by the surface it lies on and by each transaction whose end is yet to come
// (ASurfaceControl_acquire is Android 12's; this runs from 10).
struct Layer {
  ASurfaceControl* control;
  int holds;  // guarded by g_lock
  int visible;
  float applied_alpha;
  uint32_t frame_width, frame_height;
};

static void layer_drop(struct Layer* layer) {  // g_lock held
  if (--layer->holds) return;
  ASurfaceControl_release(layer->control);
  free(layer);
}

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
// Guarded by g_lock.
static ANativeWindow* g_window;
static struct Layer* g_layer;
static int g_left, g_top, g_width, g_height;  // the panel's rectangle on the surface
static int g_shown = 1;                       // the panel is on
static float g_alpha = 0;                     // how much the layer shows (Java's boot animation is under it)
static struct FramePacing g_pacing;
static int64_t g_frames;                      // frames the host has sent, all told
static int g_client = -1;                     // the host's connection
static uint32_t g_generation;                 // of g_client
static int g_on_screen;                       // a frame of this client's is the layer's buffer
static uint32_t g_on_screen_seq;
static int g_on_screen_async;  // whether the host accepts a release fence
static struct Buffer g_buffers[kBuffers];
static int g_started;
static float g_rate;      // the pictures a second the layer gets at most (0: not said)
static float g_rate_set;  // what the layer was last told

// The layer's frame rate goes with the next transaction where it changed (g_lock held). The
// call is Android 11's, looked up: this library loads from 10.
static void set_rate(ASurfaceTransaction* t) {
  static void (*set)(ASurfaceTransaction*, ASurfaceControl*, float, int8_t);
  static void (*set_strategy)(ASurfaceTransaction*, ASurfaceControl*, float, int8_t, int8_t);
  static int looked;
  if (!looked) {
    looked = 1;
    set = (void (*)(ASurfaceTransaction*, ASurfaceControl*, float, int8_t))dlsym(RTLD_DEFAULT,
                                                                                 "ASurfaceTransaction_setFrameRate");
    set_strategy = (void (*)(ASurfaceTransaction*, ASurfaceControl*, float, int8_t, int8_t))
        dlsym(RTLD_DEFAULT, "ASurfaceTransaction_setFrameRateWithChangeStrategy");
  }
  if (!g_layer || g_rate == g_rate_set) return;
  if (set_strategy && g_rate >= 119.0f)
    set_strategy(t, g_layer->control, g_rate, ANATIVEWINDOW_FRAME_RATE_COMPATIBILITY_DEFAULT,
                 1 /* ANATIVEWINDOW_CHANGE_FRAME_RATE_ALWAYS (API 31) */);
  else if (set)
    set(t, g_layer->control, g_rate, ANATIVEWINDOW_FRAME_RATE_COMPATIBILITY_DEFAULT);
  else return;
  g_rate_set = g_rate;
}

static void send_released(int fd, uint32_t seq, int fence) {
  struct DisplayPacket p = {kDisplayReleased, seq, fence >= 0 ? kDisplayHasFence : 0, 0, 0};
  struct iovec iov = {&p, sizeof p};
  struct msghdr msg = {0};
  msg.msg_iov = &iov;
  msg.msg_iovlen = 1;
  union {
    struct cmsghdr align;
    char data[CMSG_SPACE(sizeof(int))];
  } ancillary;
  if (fence >= 0) {
    memset(&ancillary, 0, sizeof ancillary);
    msg.msg_control = ancillary.data;
    msg.msg_controllen = sizeof ancillary.data;
    struct cmsghdr* cm = CMSG_FIRSTHDR(&msg);
    cm->cmsg_level = SOL_SOCKET;
    cm->cmsg_type = SCM_RIGHTS;
    cm->cmsg_len = CMSG_LEN(sizeof(int));
    memcpy(CMSG_DATA(cm), &fence, sizeof fence);
  }
  ssize_t n;
  do n = sendmsg(fd, &msg, MSG_NOSIGNAL | MSG_DONTWAIT); while (n < 0 && errno == EINTR);
  if (n != (ssize_t)sizeof p) shutdown(fd, SHUT_RDWR);
}

static void send_showing(void) {  // g_lock held
  if (g_client < 0) return;
  struct DisplayPacket p = {kDisplayShowing, g_layer != NULL, 0, 0, 0};
  send(g_client, &p, sizeof p, MSG_NOSIGNAL);
}

// A transaction's end: the frame it replaced is off the screen once its release fence
// signals. The context is the frame replaced.
struct Shown {
  uint32_t generation;
  uint32_t replaced_seq;
  int replaced, asynchronous, frame;
  struct Layer* layer;  // held
};

static void on_complete(void* context, ASurfaceTransactionStats* stats) {
  struct Shown* shown = context;
  int fence = shown->replaced
      ? ASurfaceTransactionStats_getPreviousReleaseFenceFd(stats, shown->layer->control) : -1;
  if (fence >= 0 && !shown->asynchronous) {
    struct pollfd p = {fence, POLLIN, 0};
    int ready;
    do ready = poll(&p, 1, 1000); while (ready < 0 && errno == EINTR);
    close(fence);
    fence = -1;
    if (ready <= 0) shown->replaced = 0;
  }
  const int64_t latch = shown->frame ? ASurfaceTransactionStats_getLatchTime(stats) : 0;
  pthread_mutex_lock(&g_lock);
  if (shown->generation == g_generation) {
    if (shown->frame && g_layer == shown->layer && g_layer->visible > 0) pacing_note(&g_pacing, latch);
    if (shown->replaced && g_client >= 0)
      send_released(g_client, shown->replaced_seq, fence);
  }
  layer_drop(shown->layer);
  pthread_mutex_unlock(&g_lock);
  if (fence >= 0) close(fence);
  free(shown);
}

// Shows or hides the layer, and how much (g_lock held, g_layer there).
static void set_shown(ASurfaceTransaction* t) {
  int visible = g_shown && g_on_screen && g_alpha > 0;
  if (visible != g_layer->visible) {
    ASurfaceTransaction_setVisibility(t, g_layer->control,
                                      visible ? ASURFACE_TRANSACTION_VISIBILITY_SHOW : ASURFACE_TRANSACTION_VISIBILITY_HIDE);
    g_layer->visible = visible;
  }
  if (visible && g_layer->applied_alpha != g_alpha) {
    ASurfaceTransaction_setBufferAlpha(t, g_layer->control, g_alpha);
    g_layer->applied_alpha = g_alpha;
  }
}

static void set_geometry(ASurfaceTransaction* t) {
  if (g_width > 0 && g_height > 0 && g_layer->frame_width && g_layer->frame_height) {
    ARect source = {0, 0, (int32_t)g_layer->frame_width, (int32_t)g_layer->frame_height};
    ARect dest = {g_left, g_top, g_left + g_width, g_top + g_height};
    ASurfaceTransaction_setGeometry(t, g_layer->control, &source, &dest, ANATIVEWINDOW_TRANSFORM_IDENTITY);
  }
}

static void completion(ASurfaceTransaction* t, int frame) {
  struct Shown* shown = calloc(1, sizeof *shown);
  if (!shown) return;
  shown->generation = g_generation;
  shown->replaced = g_on_screen;
  shown->replaced_seq = g_on_screen_seq;
  shown->asynchronous = g_on_screen_async;
  shown->frame = frame;
  shown->layer = g_layer;
  ++g_layer->holds;
  ASurfaceTransaction_setOnComplete(t, shown, on_complete);
}

// Places the frame on the layer (g_lock held).
static void apply(AHardwareBuffer* buffer, uint32_t width, uint32_t height, int fence, uint32_t seq, int async) {
  if (!g_layer) {
    if (buffer && g_client >= 0) {
      if (async) send_released(g_client, seq, fence);
      else if (fence < 0) send_released(g_client, seq, -1);
      else {
        struct pollfd wait = {fence, POLLIN, 0};
        if (poll(&wait, 1, 1000) > 0) send_released(g_client, seq, -1);
      }
    }
    if (fence >= 0) close(fence);
    return;
  }
  ASurfaceTransaction* t = ASurfaceTransaction_create();
  if (buffer) {
    ASurfaceTransaction_setBuffer(t, g_layer->control, buffer, fence);
    if (width != g_layer->frame_width || height != g_layer->frame_height) {
      g_layer->frame_width = width;
      g_layer->frame_height = height;
      set_geometry(t);
    }
    completion(t, 1);
    g_on_screen = 1;
    g_on_screen_seq = seq;
    g_on_screen_async = async;
  }
  set_shown(t);
  set_rate(t);
  ASurfaceTransaction_apply(t);
  ASurfaceTransaction_delete(t);
}

static void forget_buffers(void) {
  for (int i = 0; i < kBuffers; ++i) {
    if (g_buffers[i].buffer) AHardwareBuffer_release(g_buffers[i].buffer);
    g_buffers[i].buffer = NULL;
  }
}

static void serve(int fd) {
  pthread_mutex_lock(&g_lock);
  g_client = fd;
  ++g_generation;
  g_on_screen = 0;
  pacing_reset_interval(&g_pacing);
  send_showing();
  pthread_mutex_unlock(&g_lock);
  LOGI("display link: the host is here");
  for (;;) {
    struct DisplayPacket p;
    char control[CMSG_SPACE(sizeof(int) * 4)];
    struct iovec iov = {&p, sizeof p};
    struct msghdr msg = {0};
    msg.msg_iov = &iov;
    msg.msg_iovlen = 1;
    msg.msg_control = control;
    msg.msg_controllen = sizeof control;
    ssize_t n = recvmsg(fd, &msg, MSG_CMSG_CLOEXEC);
    if (n < 0 && errno == EINTR) continue;
    if (n != (ssize_t)sizeof p) break;
    int fence = -1;
    for (struct cmsghdr* c = CMSG_FIRSTHDR(&msg); c; c = CMSG_NXTHDR(&msg, c)) {
      if (c->cmsg_level != SOL_SOCKET || c->cmsg_type != SCM_RIGHTS) continue;
      int count = (int)((c->cmsg_len - CMSG_LEN(0)) / sizeof(int));
      for (int i = 0; i < count; ++i) {
        int got;
        memcpy(&got, CMSG_DATA(c) + i * sizeof(int), sizeof got);
        if (fence < 0) fence = got; else close(got);
      }
    }
    uint64_t id = (uint64_t)p.b << 32 | p.a;
    if (p.magic == kDisplayBuffer) {
      if (fence >= 0) close(fence);
      AHardwareBuffer* buffer = NULL;
      if (AHardwareBuffer_recvHandleFromUnixSocket(fd, &buffer) != 0 || !buffer) break;
      pthread_mutex_lock(&g_lock);
      int slot = -1;
      for (int i = 0; i < kBuffers; ++i)
        if (g_buffers[i].buffer && g_buffers[i].id == id) slot = i;
      for (int i = 0; slot < 0 && i < kBuffers; ++i)
        if (!g_buffers[i].buffer) slot = i;
      if (slot < 0) slot = (int)(id % kBuffers);
      if (g_buffers[slot].buffer) AHardwareBuffer_release(g_buffers[slot].buffer);
      g_buffers[slot] = (struct Buffer){id, buffer, p.c, p.d};
      pthread_mutex_unlock(&g_lock);
    } else if (p.magic == kDisplayFrame) {
      pthread_mutex_lock(&g_lock);
      struct Buffer* b = NULL;
      for (int i = 0; i < kBuffers; ++i)
        if (g_buffers[i].buffer && g_buffers[i].id == id) b = &g_buffers[i];
      if (b) {
        ++g_frames;
        apply(b->buffer, b->width, b->height, fence, p.c, p.d & kDisplayAsyncRelease);
      } else {
        if (p.d & kDisplayAsyncRelease) send_released(fd, p.c, fence);
        else if (fence < 0) send_released(fd, p.c, -1);
        else {
          struct pollfd wait = {fence, POLLIN, 0};
          if (poll(&wait, 1, 1000) > 0) send_released(fd, p.c, -1);
        }
        if (fence >= 0) close(fence);
      }
      pthread_mutex_unlock(&g_lock);
    } else {
      if (fence >= 0) close(fence);
      break;
    }
  }
  pthread_mutex_lock(&g_lock);
  g_client = -1;
  ++g_generation;
  g_on_screen = 0;
  forget_buffers();
  pacing_reset_interval(&g_pacing);
  apply(NULL, 0, 0, -1, 0, 0);  // the layer hides: what is under it shows
  pthread_mutex_unlock(&g_lock);
  close(fd);
  LOGI("display link: the host is gone");
}

static void* listen_main(void* arg) {
  (void)arg;
  struct sockaddr_un sa = {0};
  sa.sun_family = AF_UNIX;
  const size_t n = strlen(IDROID_DISPLAY_LINK_NAME);
  memcpy(sa.sun_path + 1, IDROID_DISPLAY_LINK_NAME, n);
  int ls = socket(AF_UNIX, SOCK_SEQPACKET | SOCK_CLOEXEC, 0);
  if (ls < 0 || bind(ls, (struct sockaddr*)&sa, (socklen_t)(offsetof(struct sockaddr_un, sun_path) + 1 + n)) != 0 ||
      listen(ls, 1) != 0) {
    LOGI("display link: cannot listen: %s", strerror(errno));
    if (ls >= 0) close(ls);
    return NULL;
  }
  for (;;) {
    int fd = accept4(ls, NULL, NULL, SOCK_CLOEXEC);
    if (fd < 0) {
      if (errno == EINTR) continue;
      break;
    }
    serve(fd);
  }
  close(ls);
  return NULL;
}

// The surface the layer lies on (null: none), from the panel's view.
JNIEXPORT void JNICALL Java_dev_idroid_panel_DisplayLink_setSurface(JNIEnv* env, jclass cls, jobject surface) {
  (void)cls;
  pthread_mutex_lock(&g_lock);
  if (g_layer) {
    if (g_on_screen) {
      ASurfaceTransaction* t = ASurfaceTransaction_create();
      ASurfaceTransaction_reparent(t, g_layer->control, NULL);
      ASurfaceTransaction_setVisibility(t, g_layer->control, ASURFACE_TRANSACTION_VISIBILITY_HIDE);
      completion(t, 0);
      ASurfaceTransaction_apply(t);
      ASurfaceTransaction_delete(t);
    }
    layer_drop(g_layer);
  }
  if (g_window) ANativeWindow_release(g_window);
  g_layer = NULL;
  g_window = surface ? ANativeWindow_fromSurface(env, surface) : NULL;
  ASurfaceControl* control = g_window ? ASurfaceControl_createFromWindow(g_window, "iDroid panel") : NULL;
  if (control) {
    g_layer = calloc(1, sizeof *g_layer);
    g_layer->control = control;
    g_layer->holds = 1;
    g_layer->visible = -1;
    g_layer->applied_alpha = -1;
    ASurfaceTransaction* t = ASurfaceTransaction_create();
    ASurfaceTransaction_setZOrder(t, control, 1);
    ASurfaceTransaction_setBufferTransparency(t, control, ASURFACE_TRANSACTION_TRANSPARENCY_OPAQUE);
    ASurfaceTransaction_setVisibility(t, control, ASURFACE_TRANSACTION_VISIBILITY_HIDE);
    g_layer->visible = 0;
    g_rate_set = 0;
    set_rate(t);
    ASurfaceTransaction_apply(t);
    ASurfaceTransaction_delete(t);
  }
  g_on_screen = 0;
  pacing_reset_interval(&g_pacing);
  send_showing();
  if (!g_started) {
    g_started = 1;
    pthread_t t;
    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
    pthread_create(&t, &attr, listen_main, NULL);
    pthread_attr_destroy(&attr);
  }
  pthread_mutex_unlock(&g_lock);
}

// How many pictures a second the host sends at most.
JNIEXPORT void JNICALL Java_dev_idroid_panel_DisplayLink_setFrameRate(JNIEnv* env, jclass cls, jfloat hz) {
  (void)env;
  (void)cls;
  pthread_mutex_lock(&g_lock);
  g_rate = hz;
  if (g_layer && g_rate != g_rate_set) {
    ASurfaceTransaction* t = ASurfaceTransaction_create();
    set_rate(t);
    ASurfaceTransaction_apply(t);
    ASurfaceTransaction_delete(t);
  }
  pthread_mutex_unlock(&g_lock);
}

// The panel's rectangle on the surface, in its pixels, and whether the panel is on.
JNIEXPORT void JNICALL Java_dev_idroid_panel_DisplayLink_setPanel(JNIEnv* env, jclass cls, jint left, jint top,
                                                                   jint width, jint height, jboolean on) {
  (void)env;
  (void)cls;
  pthread_mutex_lock(&g_lock);
  const int geometry_changed = left != g_left || top != g_top || width != g_width || height != g_height;
  const int visibility_changed = g_shown != on;
  g_left = left, g_top = top, g_width = width, g_height = height;
  g_shown = on;
  if (g_layer && (geometry_changed || visibility_changed)) {
    ASurfaceTransaction* t = ASurfaceTransaction_create();
    if (geometry_changed) set_geometry(t);
    set_shown(t);
    ASurfaceTransaction_apply(t);
    ASurfaceTransaction_delete(t);
  }
  pthread_mutex_unlock(&g_lock);
}

// How much the layer shows, from 0 (hidden) to 1: the panel fades in over the boot animation.
JNIEXPORT void JNICALL Java_dev_idroid_panel_DisplayLink_setAlpha(JNIEnv* env, jclass cls, jfloat alpha) {
  (void)env;
  (void)cls;
  if (alpha < 0) alpha = 0;
  if (alpha > 1) alpha = 1;
  pthread_mutex_lock(&g_lock);
  if (alpha != g_alpha) {
    g_alpha = alpha;
    if (g_layer) {
      ASurfaceTransaction* t = ASurfaceTransaction_create();
      set_shown(t);
      ASurfaceTransaction_apply(t);
      ASurfaceTransaction_delete(t);
    }
  }
  pthread_mutex_unlock(&g_lock);
}

// How many frames the host has sent: the panel tells from them when iOS's screen moves.
JNIEXPORT jlong JNICALL Java_dev_idroid_panel_DisplayLink_frameCount(JNIEnv* env, jclass cls) {
  (void)env;
  (void)cls;
  pthread_mutex_lock(&g_lock);
  int64_t n = g_frames;
  pthread_mutex_unlock(&g_lock);
  return n;
}

JNIEXPORT void JNICALL Java_dev_idroid_panel_DisplayLink_readPacing(JNIEnv* env, jclass cls, jlongArray out) {
  (void)cls;
  struct timespec now;
  clock_gettime(CLOCK_MONOTONIC, &now);
  const int64_t ns = (int64_t)now.tv_sec * 1000000000 + now.tv_nsec;
  pthread_mutex_lock(&g_lock);
  struct FramePacing snapshot = g_pacing;
  pthread_mutex_unlock(&g_lock);
  const jlong values[2] = {snapshot.frames, pacing_p95(&snapshot, ns)};
  (*env)->SetLongArrayRegion(env, out, 0, 2, values);
}
