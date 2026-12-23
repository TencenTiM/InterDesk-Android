#include <android/log.h>
#include <dlfcn.h>
#include <jni.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "interdesk_ffi.h"

#define LOG_TAG "InterDeskJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

/* =========================================================================
 * Dynamic symbol table for libinterdesk_ffi.so (allows building & running
 * cleanly before or after libinterdesk_ffi.so is bundled into jniLibs).
 * ========================================================================= */

typedef uint16_t (*fn_protocol_version)(void);
typedef IdRuntime *(*fn_runtime_create)(void);
typedef void (*fn_runtime_destroy)(IdRuntime *);
typedef uint8_t (*fn_negotiate_path)(uint32_t, uint32_t, uint8_t, uint8_t);

typedef IdQuicServer *(*fn_quic_server_start)(IdRuntime *, const char *, uint16_t *, char *, size_t);
typedef IdQuicSession *(*fn_quic_server_accept)(IdRuntime *, IdQuicServer *, uint32_t);
typedef void (*fn_quic_server_destroy)(IdQuicServer *);
typedef IdQuicSession *(*fn_quic_connect)(IdRuntime *, const char *, const char *, uint32_t);
typedef void (*fn_quic_session_destroy)(IdQuicSession *);

typedef IdFfiStatus (*fn_quic_send_video_frame)(IdQuicSession *, const IdVideoFrameMeta *, const uint8_t *, size_t);
typedef IdFfiStatus (*fn_quic_try_recv_video_frame)(IdQuicSession *, IdVideoFrameMeta *, uint8_t *, size_t, size_t *);
typedef IdFfiStatus (*fn_quic_wait_video_frame)(IdQuicSession *, uint32_t, IdVideoFrameMeta *, uint8_t *, size_t, size_t *);
typedef IdFfiStatus (*fn_quic_send_channel_msg)(IdQuicSession *, uint8_t, const uint8_t *, size_t);
typedef IdFfiStatus (*fn_quic_try_recv_channel_msg)(IdQuicSession *, uint8_t *, uint8_t *, size_t, size_t *);
typedef IdFfiStatus (*fn_quic_wait_channel_msg)(IdQuicSession *, uint32_t, uint8_t *, uint8_t *, size_t, size_t *);
typedef IdFfiStatus (*fn_quic_get_stats)(IdQuicSession *, IdQuicStats *);
typedef IdFfiStatus (*fn_quic_get_media_target)(IdQuicSession *, IdMediaEncodingTarget *);
typedef IdFfiStatus (*fn_quic_get_media_stats)(IdQuicSession *, IdMediaPipelineStats *);

typedef IdMediaSender *(*fn_media_sender_create)(uint32_t, uint8_t, uint8_t);
typedef void (*fn_media_sender_destroy)(IdMediaSender *);
typedef IdFfiStatus (*fn_media_sender_submit_frame)(IdMediaSender *, const IdVideoFrameMeta *, const uint8_t *, size_t, uint32_t *);
typedef IdFfiStatus (*fn_media_sender_on_control)(IdMediaSender *, const uint8_t *, size_t, uint8_t *);
typedef IdFfiStatus (*fn_media_sender_pop_datagram)(IdMediaSender *, uint8_t *, size_t, size_t *);
typedef IdFfiStatus (*fn_media_sender_configure_secure_udp)(IdMediaSender *, const uint8_t *, int32_t, const uint8_t *, uint32_t, uint64_t);
typedef IdFfiStatus (*fn_media_sender_update_metrics)(IdMediaSender *, uint64_t, uint32_t, uint32_t, IdMediaEncodingTarget *);
typedef IdFfiStatus (*fn_media_sender_set_fec_suppressed)(IdMediaSender *, uint8_t);
typedef IdFfiStatus (*fn_media_sender_get_stats)(IdMediaSender *, IdMediaPipelineStats *);
typedef IdFfiStatus (*fn_media_sender_get_target)(IdMediaSender *, IdMediaEncodingTarget *);

typedef IdMediaReceiver *(*fn_media_receiver_create)(uint32_t, uint8_t);
typedef void (*fn_media_receiver_destroy)(IdMediaReceiver *);
typedef IdFfiStatus (*fn_media_receiver_on_datagram)(IdMediaReceiver *, const uint8_t *, size_t, uint64_t);
typedef IdFfiStatus (*fn_media_receiver_poll)(IdMediaReceiver *, uint64_t, uint8_t, uint64_t);
typedef IdFfiStatus (*fn_media_receiver_pop_frame)(IdMediaReceiver *, IdVideoFrameMeta *, uint8_t *, size_t, size_t *);
typedef IdFfiStatus (*fn_media_receiver_pop_control)(IdMediaReceiver *, uint8_t *, size_t, size_t *);
typedef IdFfiStatus (*fn_media_receiver_get_stats)(IdMediaReceiver *, IdMediaPipelineStats *);

typedef IdRouteCoordinator *(*fn_route_coordinator_create)(uint8_t, const IdRouteUpgradePolicy *);
typedef void (*fn_route_coordinator_destroy)(IdRouteCoordinator *);
typedef IdFfiStatus (*fn_route_coordinator_get_state)(IdRouteCoordinator *, uint64_t *, uint8_t *);
typedef IdFfiStatus (*fn_route_coordinator_update_active_metrics)(IdRouteCoordinator *, const IdPathMetrics *);
typedef IdFfiStatus (*fn_route_coordinator_begin_shadow_probe)(IdRouteCoordinator *, uint8_t, uint64_t *);
typedef IdFfiStatus (*fn_route_coordinator_try_commit_upgrade)(IdRouteCoordinator *, uint64_t, uint8_t, const IdPathMetrics *, IdRouteSwitchDecision *);
typedef IdFfiStatus (*fn_route_coordinator_force_failover)(IdRouteCoordinator *, uint8_t, uint64_t *);

typedef struct IdFfiApi {
    int loaded;
    char error_msg[256];
    void *dl_handle;

    fn_protocol_version protocol_version;
    fn_runtime_create runtime_create;
    fn_runtime_destroy runtime_destroy;
    fn_negotiate_path negotiate_path;

    fn_quic_server_start quic_server_start;
    fn_quic_server_accept quic_server_accept;
    fn_quic_server_destroy quic_server_destroy;
    fn_quic_connect quic_connect;
    fn_quic_session_destroy quic_session_destroy;

    fn_quic_send_video_frame quic_send_video_frame;
    fn_quic_try_recv_video_frame quic_try_recv_video_frame;
    fn_quic_wait_video_frame quic_wait_video_frame;
    fn_quic_send_channel_msg quic_send_channel_msg;
    fn_quic_try_recv_channel_msg quic_try_recv_channel_msg;
    fn_quic_wait_channel_msg quic_wait_channel_msg;
    fn_quic_get_stats quic_get_stats;
    fn_quic_get_media_target quic_get_media_target;
    fn_quic_get_media_stats quic_get_media_stats;

    fn_media_sender_create media_sender_create;
    fn_media_sender_destroy media_sender_destroy;
    fn_media_sender_submit_frame media_sender_submit_frame;
    fn_media_sender_on_control media_sender_on_control;
    fn_media_sender_pop_datagram media_sender_pop_datagram;
    fn_media_sender_configure_secure_udp media_sender_configure_secure_udp;
    fn_media_sender_update_metrics media_sender_update_metrics;
    fn_media_sender_set_fec_suppressed media_sender_set_fec_suppressed;
    fn_media_sender_get_stats media_sender_get_stats;
    fn_media_sender_get_target media_sender_get_target;

    fn_media_receiver_create media_receiver_create;
    fn_media_receiver_destroy media_receiver_destroy;
    fn_media_receiver_on_datagram media_receiver_on_datagram;
    fn_media_receiver_poll media_receiver_poll;
    fn_media_receiver_pop_frame media_receiver_pop_frame;
    fn_media_receiver_pop_control media_receiver_pop_control;
    fn_media_receiver_get_stats media_receiver_get_stats;

    fn_route_coordinator_create route_coordinator_create;
    fn_route_coordinator_destroy route_coordinator_destroy;
    fn_route_coordinator_get_state route_coordinator_get_state;
    fn_route_coordinator_update_active_metrics route_coordinator_update_active_metrics;
    fn_route_coordinator_begin_shadow_probe route_coordinator_begin_shadow_probe;
    fn_route_coordinator_try_commit_upgrade route_coordinator_try_commit_upgrade;
    fn_route_coordinator_force_failover route_coordinator_force_failover;
} IdFfiApi;

static IdFfiApi g_api;
static pthread_once_t g_api_once = PTHREAD_ONCE_INIT;

/* Per-thread reusable scratch buffer for blocking wait_* JNI calls so 60-120Hz video/channel
 * receive loops avoid per-frame malloc/free without pinning JVM arrays during condvar waits. */
typedef struct TlsWaitBuf {
    uint8_t *data;
    size_t   cap;
} TlsWaitBuf;

static pthread_key_t g_tls_wait_buf_key;
static int g_tls_wait_buf_key_ready = 0;

static void destroy_tls_wait_buf(void *ptr) {
    TlsWaitBuf *b = (TlsWaitBuf *) ptr;
    if (!b) return;
    free(b->data);
    free(b);
}

static uint8_t *acquire_tls_wait_buf(size_t needed) {
    size_t want = needed > 0 ? needed : 1;
    if (!g_tls_wait_buf_key_ready) return NULL;
    TlsWaitBuf *b = (TlsWaitBuf *) pthread_getspecific(g_tls_wait_buf_key);
    if (!b) {
        b = (TlsWaitBuf *) calloc(1, sizeof(TlsWaitBuf));
        if (!b) return NULL;
        pthread_setspecific(g_tls_wait_buf_key, b);
    }
    if (b->cap < want) {
        uint8_t *grown = (uint8_t *) realloc(b->data, want);
        if (!grown) return NULL;
        b->data = grown;
        b->cap = want;
    }
    return b->data;
}

#define RESOLVE_SYM(field, sym_name) do { \
    g_api.field = dlsym(h, sym_name); \
    if (!g_api.field) { \
        snprintf(g_api.error_msg, sizeof(g_api.error_msg), "Missing symbol: %s", sym_name); \
        LOGE("%s", g_api.error_msg); \
        return; \
    } \
} while (0)

#define RESOLVE_OPT_SYM(field, sym_name) do { \
    g_api.field = dlsym(h, sym_name); \
} while (0)

static void init_ffi_api_once(void) {
    memset(&g_api, 0, sizeof(g_api));
    if (pthread_key_create(&g_tls_wait_buf_key, destroy_tls_wait_buf) == 0) {
        g_tls_wait_buf_key_ready = 1;
    }
    void *h = dlopen("libinterdesk_ffi.so", RTLD_NOW | RTLD_LOCAL);
    if (!h) {
        const char *err = dlerror();
        snprintf(g_api.error_msg, sizeof(g_api.error_msg),
                 "dlopen(libinterdesk_ffi.so) failed: %s", err ? err : "unknown");
        LOGI("%s", g_api.error_msg);
        return;
    }
    g_api.dl_handle = h;

    RESOLVE_SYM(protocol_version, "interdesk_protocol_version");
    RESOLVE_SYM(runtime_create, "interdesk_runtime_create");
    RESOLVE_SYM(runtime_destroy, "interdesk_runtime_destroy");
    RESOLVE_SYM(negotiate_path, "interdesk_negotiate_path");

    RESOLVE_SYM(quic_server_start, "interdesk_quic_server_start");
    RESOLVE_SYM(quic_server_accept, "interdesk_quic_server_accept");
    RESOLVE_SYM(quic_server_destroy, "interdesk_quic_server_destroy");
    RESOLVE_SYM(quic_connect, "interdesk_quic_connect");
    RESOLVE_SYM(quic_session_destroy, "interdesk_quic_session_destroy");

    RESOLVE_SYM(quic_send_video_frame, "interdesk_quic_send_video_frame");
    RESOLVE_SYM(quic_try_recv_video_frame, "interdesk_quic_try_recv_video_frame");
    RESOLVE_OPT_SYM(quic_wait_video_frame, "interdesk_quic_wait_video_frame");
    RESOLVE_SYM(quic_send_channel_msg, "interdesk_quic_send_channel_msg");
    RESOLVE_SYM(quic_try_recv_channel_msg, "interdesk_quic_try_recv_channel_msg");
    RESOLVE_OPT_SYM(quic_wait_channel_msg, "interdesk_quic_wait_channel_msg");
    RESOLVE_SYM(quic_get_stats, "interdesk_quic_get_stats");
    RESOLVE_SYM(quic_get_media_target, "interdesk_quic_get_media_target");
    RESOLVE_SYM(quic_get_media_stats, "interdesk_quic_get_media_stats");

    RESOLVE_SYM(media_sender_create, "interdesk_media_sender_create");
    RESOLVE_SYM(media_sender_destroy, "interdesk_media_sender_destroy");
    RESOLVE_SYM(media_sender_submit_frame, "interdesk_media_sender_submit_frame");
    RESOLVE_SYM(media_sender_on_control, "interdesk_media_sender_on_control");
    RESOLVE_SYM(media_sender_pop_datagram, "interdesk_media_sender_pop_datagram");
    RESOLVE_OPT_SYM(media_sender_configure_secure_udp, "interdesk_media_sender_configure_secure_udp");
    RESOLVE_SYM(media_sender_update_metrics, "interdesk_media_sender_update_metrics");
    RESOLVE_SYM(media_sender_set_fec_suppressed, "interdesk_media_sender_set_fec_suppressed");
    RESOLVE_SYM(media_sender_get_stats, "interdesk_media_sender_get_stats");
    RESOLVE_SYM(media_sender_get_target, "interdesk_media_sender_get_target");

    RESOLVE_SYM(media_receiver_create, "interdesk_media_receiver_create");
    RESOLVE_SYM(media_receiver_destroy, "interdesk_media_receiver_destroy");
    RESOLVE_SYM(media_receiver_on_datagram, "interdesk_media_receiver_on_datagram");
    RESOLVE_SYM(media_receiver_poll, "interdesk_media_receiver_poll");
    RESOLVE_SYM(media_receiver_pop_frame, "interdesk_media_receiver_pop_frame");
    RESOLVE_SYM(media_receiver_pop_control, "interdesk_media_receiver_pop_control");
    RESOLVE_SYM(media_receiver_get_stats, "interdesk_media_receiver_get_stats");

    RESOLVE_SYM(route_coordinator_create, "interdesk_route_coordinator_create");
    RESOLVE_SYM(route_coordinator_destroy, "interdesk_route_coordinator_destroy");
    RESOLVE_SYM(route_coordinator_get_state, "interdesk_route_coordinator_get_state");
    RESOLVE_SYM(route_coordinator_update_active_metrics, "interdesk_route_coordinator_update_active_metrics");
    RESOLVE_SYM(route_coordinator_begin_shadow_probe, "interdesk_route_coordinator_begin_shadow_probe");
    RESOLVE_SYM(route_coordinator_try_commit_upgrade, "interdesk_route_coordinator_try_commit_upgrade");
    RESOLVE_SYM(route_coordinator_force_failover, "interdesk_route_coordinator_force_failover");

    g_api.loaded = 1;
    LOGI("libinterdesk_ffi.so loaded successfully (protocol_version=%u)", g_api.protocol_version());
}

static inline int ensure_ffi_loaded(void) {
    pthread_once(&g_api_once, init_ffi_api_once);
    return g_api.loaded;
}

static void write_video_meta_to_jlong(JNIEnv *env, jlongArray out_meta, const IdVideoFrameMeta *m) {
    jlong vals[6];
    vals[0] = (jlong) m->frame_id;
    vals[1] = (jlong) m->capture_timestamp_us;
    vals[2] = (jlong) m->width;
    vals[3] = (jlong) m->height;
    vals[4] = (jlong) m->codec_flag;
    vals[5] = (jlong) m->is_key_frame;
    (*env)->SetLongArrayRegion(env, out_meta, 0, 6, vals);
}

static void write_pipeline_stats_to_jlong(JNIEnv *env, jlongArray out_stats, const IdMediaPipelineStats *s) {
    jlong vals[13];
    vals[0]  = (jlong) s->frames_submitted;
    vals[1]  = (jlong) s->data_datagrams_sent;
    vals[2]  = (jlong) s->fec_datagrams_sent;
    vals[3]  = (jlong) s->retransmit_datagrams_sent;
    vals[4]  = (jlong) s->nacks_received;
    vals[5]  = (jlong) s->feedbacks_received;
    vals[6]  = (jlong) s->key_frame_requests_received;
    vals[7]  = (jlong) s->frames_delivered_direct;
    vals[8]  = (jlong) s->frames_delivered_fec;
    vals[9]  = (jlong) s->frames_delivered_nack;
    vals[10] = (jlong) s->frames_dropped;
    vals[11] = (jlong) s->nacks_sent;
    vals[12] = (jlong) s->key_frame_requests_sent;
    (*env)->SetLongArrayRegion(env, out_stats, 0, 13, vals);
}

static void write_media_target(JNIEnv *env, jintArray out_ints, jfloatArray out_float, const IdMediaEncodingTarget *t) {
    jint ivals[3];
    ivals[0] = (jint) t->target_bitrate_kbps;
    ivals[1] = (jint) t->target_fps;
    ivals[2] = (jint) t->request_idr;
    (*env)->SetIntArrayRegion(env, out_ints, 0, 3, ivals);
    jfloat fval = t->recommended_fec_ratio;
    (*env)->SetFloatArrayRegion(env, out_float, 0, 1, &fval);
}

/* =========================================================================
 * JNI Entry Points — com.interdesk.rustcore.NativeBridge
 * ========================================================================= */

#define JNI_FN(name) Java_com_interdesk_rustcore_NativeBridge_##name

JNIEXPORT jboolean JNICALL JNI_FN(nativeIsFfiLoaded)(JNIEnv *env, jclass clazz) {
    return ensure_ffi_loaded() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL JNI_FN(nativeLastLoadError)(JNIEnv *env, jclass clazz) {
    ensure_ffi_loaded();
    return (*env)->NewStringUTF(env, g_api.error_msg);
}

JNIEXPORT jint JNICALL JNI_FN(nativeProtocolVersion)(JNIEnv *env, jclass clazz) {
    if (!ensure_ffi_loaded()) return 0;
    return (jint) g_api.protocol_version();
}

JNIEXPORT jint JNICALL JNI_FN(nativeNegotiatePath)(
    JNIEnv *env, jclass clazz,
    jint local_caps, jint remote_caps, jboolean allow_quic, jboolean allow_p2p
) {
    if (!ensure_ffi_loaded()) return ID_PATH_LEGACY_TCP_RELAY;
    return (jint) g_api.negotiate_path(
        (uint32_t) local_caps,
        (uint32_t) remote_caps,
        allow_quic ? 1 : 0,
        allow_p2p ? 1 : 0
    );
}

JNIEXPORT jlong JNICALL JNI_FN(nativeRuntimeCreate)(JNIEnv *env, jclass clazz) {
    if (!ensure_ffi_loaded()) return 0;
    return (jlong)(uintptr_t) g_api.runtime_create();
}

JNIEXPORT void JNICALL JNI_FN(nativeRuntimeDestroy)(JNIEnv *env, jclass clazz, jlong rt) {
    if (!ensure_ffi_loaded() || rt == 0) return;
    g_api.runtime_destroy((IdRuntime *)(uintptr_t) rt);
}

JNIEXPORT jlong JNICALL JNI_FN(nativeQuicServerStart)(
    JNIEnv *env, jclass clazz,
    jlong rt, jstring bind_addr, jintArray out_port, jobjectArray out_fp
) {
    if (!ensure_ffi_loaded() || rt == 0 || !bind_addr) return 0;
    const char *addr_c = (*env)->GetStringUTFChars(env, bind_addr, NULL);
    if (!addr_c) return 0;
    uint16_t port = 0;
    char fp_buf[ID_FINGERPRINT_HEX_BUF_MIN];
    memset(fp_buf, 0, sizeof(fp_buf));

    IdQuicServer *srv = g_api.quic_server_start(
        (IdRuntime *)(uintptr_t) rt, addr_c, &port, fp_buf, sizeof(fp_buf)
    );
    (*env)->ReleaseStringUTFChars(env, bind_addr, addr_c);
    if (!srv) return 0;

    if (out_port) {
        jint p = (jint) port;
        (*env)->SetIntArrayRegion(env, out_port, 0, 1, &p);
    }
    if (out_fp) {
        jstring fp_str = (*env)->NewStringUTF(env, fp_buf);
        (*env)->SetObjectArrayElement(env, out_fp, 0, fp_str);
        (*env)->DeleteLocalRef(env, fp_str);
    }
    return (jlong)(uintptr_t) srv;
}

JNIEXPORT jlong JNICALL JNI_FN(nativeQuicServerAccept)(
    JNIEnv *env, jclass clazz, jlong rt, jlong server, jint timeout_ms
) {
    if (!ensure_ffi_loaded() || rt == 0 || server == 0) return 0;
    IdQuicSession *sess = g_api.quic_server_accept(
        (IdRuntime *)(uintptr_t) rt,
        (IdQuicServer *)(uintptr_t) server,
        (uint32_t) timeout_ms
    );
    return (jlong)(uintptr_t) sess;
}

JNIEXPORT void JNICALL JNI_FN(nativeQuicServerDestroy)(JNIEnv *env, jclass clazz, jlong server) {
    if (!ensure_ffi_loaded() || server == 0) return;
    g_api.quic_server_destroy((IdQuicServer *)(uintptr_t) server);
}

JNIEXPORT jlong JNICALL JNI_FN(nativeQuicConnect)(
    JNIEnv *env, jclass clazz, jlong rt, jstring addr, jstring expected_fp, jint timeout_ms
) {
    if (!ensure_ffi_loaded() || rt == 0 || !addr || !expected_fp) return 0;
    const char *addr_c = (*env)->GetStringUTFChars(env, addr, NULL);
    const char *fp_c = (*env)->GetStringUTFChars(env, expected_fp, NULL);
    IdQuicSession *sess = NULL;
    if (addr_c && fp_c) {
        sess = g_api.quic_connect((IdRuntime *)(uintptr_t) rt, addr_c, fp_c, (uint32_t) timeout_ms);
    }
    if (addr_c) (*env)->ReleaseStringUTFChars(env, addr, addr_c);
    if (fp_c) (*env)->ReleaseStringUTFChars(env, expected_fp, fp_c);
    return (jlong)(uintptr_t) sess;
}

JNIEXPORT void JNICALL JNI_FN(nativeQuicSessionDestroy)(JNIEnv *env, jclass clazz, jlong session) {
    if (!ensure_ffi_loaded() || session == 0) return;
    g_api.quic_session_destroy((IdQuicSession *)(uintptr_t) session);
}

JNIEXPORT jint JNICALL JNI_FN(nativeQuicSendVideoFrame)(
    JNIEnv *env, jclass clazz, jlong session,
    jlong frame_id, jlong capture_ts_us, jint width, jint height, jint codec_flag, jboolean is_key_frame,
    jbyteArray data, jint data_len
) {
    if (!ensure_ffi_loaded() || session == 0 || !data || data_len < 0) return ID_FFI_INVALID_ARGUMENT;
    IdVideoFrameMeta meta;
    memset(&meta, 0, sizeof(meta));
    meta.frame_id = (uint64_t) frame_id;
    meta.capture_timestamp_us = (uint64_t) capture_ts_us;
    meta.width = (uint16_t) width;
    meta.height = (uint16_t) height;
    meta.codec_flag = (uint8_t) codec_flag;
    meta.is_key_frame = is_key_frame ? 1 : 0;

    jbyte *bytes = (*env)->GetByteArrayElements(env, data, NULL);
    if (!bytes) return ID_FFI_INTERNAL_ERROR;
    IdFfiStatus st = g_api.quic_send_video_frame(
        (IdQuicSession *)(uintptr_t) session, &meta, (const uint8_t *) bytes, (size_t) data_len
    );
    (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeQuicTryRecvVideoFrame)(
    JNIEnv *env, jclass clazz, jlong session,
    jlongArray out_meta, jbyteArray out_buf, jintArray out_written
) {
    if (!ensure_ffi_loaded() || session == 0 || !out_meta || !out_buf || !out_written) return ID_FFI_INVALID_ARGUMENT;
    jsize cap = (*env)->GetArrayLength(env, out_buf);
    jbyte *bytes = (*env)->GetByteArrayElements(env, out_buf, NULL);
    if (!bytes) return ID_FFI_INTERNAL_ERROR;

    IdVideoFrameMeta meta;
    memset(&meta, 0, sizeof(meta));
    size_t written = 0;
    IdFfiStatus st = g_api.quic_try_recv_video_frame(
        (IdQuicSession *)(uintptr_t) session, &meta, (uint8_t *) bytes, (size_t) cap, &written
    );
    (*env)->ReleaseByteArrayElements(env, out_buf, bytes, st == ID_FFI_OK ? 0 : JNI_ABORT);

    jint w = (jint) written;
    (*env)->SetIntArrayRegion(env, out_written, 0, 1, &w);
    if (st == ID_FFI_OK) {
        write_video_meta_to_jlong(env, out_meta, &meta);
    }
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeQuicWaitVideoFrame)(
    JNIEnv *env, jclass clazz, jlong session, jint timeout_ms,
    jlongArray out_meta, jbyteArray out_buf, jintArray out_written
) {
    if (!ensure_ffi_loaded() || session == 0 || !out_meta || !out_buf || !out_written) return ID_FFI_INVALID_ARGUMENT;
    if (!g_api.quic_wait_video_frame) return ID_FFI_NOT_READY;

    jsize cap = (*env)->GetArrayLength(env, out_buf);
    uint8_t *tmp = acquire_tls_wait_buf((size_t)(cap > 0 ? cap : 1));
    int heap_fallback = 0;
    if (!tmp) {
        tmp = (uint8_t *) malloc((size_t)(cap > 0 ? cap : 1));
        if (!tmp) return ID_FFI_INTERNAL_ERROR;
        heap_fallback = 1;
    }

    IdVideoFrameMeta meta;
    memset(&meta, 0, sizeof(meta));
    size_t written = 0;
    IdFfiStatus st = g_api.quic_wait_video_frame(
        (IdQuicSession *)(uintptr_t) session, (uint32_t) timeout_ms, &meta, tmp, (size_t) cap, &written
    );
    if (st == ID_FFI_OK && written > 0) {
        (*env)->SetByteArrayRegion(env, out_buf, 0, (jsize) written, (const jbyte *) tmp);
    }
    if (heap_fallback) free(tmp);

    jint w = (jint) written;
    (*env)->SetIntArrayRegion(env, out_written, 0, 1, &w);
    if (st == ID_FFI_OK) {
        write_video_meta_to_jlong(env, out_meta, &meta);
    }
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeQuicSendChannelMsg)(
    JNIEnv *env, jclass clazz, jlong session, jint channel_kind, jbyteArray data, jint data_len
) {
    if (!ensure_ffi_loaded() || session == 0 || !data || data_len < 0) return ID_FFI_INVALID_ARGUMENT;
    jbyte *bytes = (*env)->GetByteArrayElements(env, data, NULL);
    if (!bytes) return ID_FFI_INTERNAL_ERROR;
    IdFfiStatus st = g_api.quic_send_channel_msg(
        (IdQuicSession *)(uintptr_t) session, (uint8_t) channel_kind, (const uint8_t *) bytes, (size_t) data_len
    );
    (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeQuicTryRecvChannelMsg)(
    JNIEnv *env, jclass clazz, jlong session,
    jintArray out_channel, jbyteArray out_buf, jintArray out_written
) {
    if (!ensure_ffi_loaded() || session == 0 || !out_channel || !out_buf || !out_written) return ID_FFI_INVALID_ARGUMENT;
    jsize cap = (*env)->GetArrayLength(env, out_buf);
    jbyte *bytes = (*env)->GetByteArrayElements(env, out_buf, NULL);
    if (!bytes) return ID_FFI_INTERNAL_ERROR;

    uint8_t ch = 0;
    size_t written = 0;
    IdFfiStatus st = g_api.quic_try_recv_channel_msg(
        (IdQuicSession *)(uintptr_t) session, &ch, (uint8_t *) bytes, (size_t) cap, &written
    );
    (*env)->ReleaseByteArrayElements(env, out_buf, bytes, st == ID_FFI_OK ? 0 : JNI_ABORT);

    jint ch_i = (jint) ch;
    jint w = (jint) written;
    (*env)->SetIntArrayRegion(env, out_channel, 0, 1, &ch_i);
    (*env)->SetIntArrayRegion(env, out_written, 0, 1, &w);
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeQuicWaitChannelMsg)(
    JNIEnv *env, jclass clazz, jlong session, jint timeout_ms,
    jintArray out_channel, jbyteArray out_buf, jintArray out_written
) {
    if (!ensure_ffi_loaded() || session == 0 || !out_channel || !out_buf || !out_written) return ID_FFI_INVALID_ARGUMENT;
    if (!g_api.quic_wait_channel_msg) return ID_FFI_NOT_READY;

    jsize cap = (*env)->GetArrayLength(env, out_buf);
    uint8_t *tmp = acquire_tls_wait_buf((size_t)(cap > 0 ? cap : 1));
    int heap_fallback = 0;
    if (!tmp) {
        tmp = (uint8_t *) malloc((size_t)(cap > 0 ? cap : 1));
        if (!tmp) return ID_FFI_INTERNAL_ERROR;
        heap_fallback = 1;
    }

    uint8_t ch = 0;
    size_t written = 0;
    IdFfiStatus st = g_api.quic_wait_channel_msg(
        (IdQuicSession *)(uintptr_t) session, (uint32_t) timeout_ms, &ch, tmp, (size_t) cap, &written
    );
    if (st == ID_FFI_OK && written > 0) {
        (*env)->SetByteArrayRegion(env, out_buf, 0, (jsize) written, (const jbyte *) tmp);
    }
    if (heap_fallback) free(tmp);

    jint ch_i = (jint) ch;
    jint w = (jint) written;
    (*env)->SetIntArrayRegion(env, out_channel, 0, 1, &ch_i);
    (*env)->SetIntArrayRegion(env, out_written, 0, 1, &w);
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeQuicGetStats)(JNIEnv *env, jclass clazz, jlong session, jlongArray out_stats) {
    if (!ensure_ffi_loaded() || session == 0 || !out_stats) return ID_FFI_INVALID_ARGUMENT;
    IdQuicStats s;
    memset(&s, 0, sizeof(s));
    IdFfiStatus st = g_api.quic_get_stats((IdQuicSession *)(uintptr_t) session, &s);
    if (st == ID_FFI_OK) {
        jlong vals[7] = {
            (jlong) s.rtt_us, (jlong) s.cwnd_bytes, (jlong) s.lost_packets,
            (jlong) s.sent_packets, (jlong) s.sent_bytes, (jlong) s.recv_bytes,
            (jlong) s.max_datagram_size
        };
        (*env)->SetLongArrayRegion(env, out_stats, 0, 7, vals);
    }
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeQuicGetMediaTarget)(
    JNIEnv *env, jclass clazz, jlong session, jintArray out_ints, jfloatArray out_float
) {
    if (!ensure_ffi_loaded() || session == 0 || !out_ints || !out_float) return ID_FFI_INVALID_ARGUMENT;
    IdMediaEncodingTarget t;
    memset(&t, 0, sizeof(t));
    IdFfiStatus st = g_api.quic_get_media_target((IdQuicSession *)(uintptr_t) session, &t);
    if (st == ID_FFI_OK) write_media_target(env, out_ints, out_float, &t);
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeQuicGetMediaStats)(JNIEnv *env, jclass clazz, jlong session, jlongArray out_stats) {
    if (!ensure_ffi_loaded() || session == 0 || !out_stats) return ID_FFI_INVALID_ARGUMENT;
    IdMediaPipelineStats s;
    memset(&s, 0, sizeof(s));
    IdFfiStatus st = g_api.quic_get_media_stats((IdQuicSession *)(uintptr_t) session, &s);
    if (st == ID_FFI_OK) write_pipeline_stats_to_jlong(env, out_stats, &s);
    return (jint) st;
}

/* --- Pure-Byte Media Sender --- */

JNIEXPORT jlong JNICALL JNI_FN(nativeMediaSenderCreate)(
    JNIEnv *env, jclass clazz, jint max_datagram_size, jboolean enable_fec, jboolean enable_nack
) {
    if (!ensure_ffi_loaded()) return 0;
    return (jlong)(uintptr_t) g_api.media_sender_create(
        (uint32_t) max_datagram_size, enable_fec ? 1 : 0, enable_nack ? 1 : 0
    );
}

JNIEXPORT void JNICALL JNI_FN(nativeMediaSenderDestroy)(JNIEnv *env, jclass clazz, jlong sender) {
    if (!ensure_ffi_loaded() || sender == 0) return;
    g_api.media_sender_destroy((IdMediaSender *)(uintptr_t) sender);
}

JNIEXPORT jint JNICALL JNI_FN(nativeMediaSenderSubmitFrame)(
    JNIEnv *env, jclass clazz, jlong sender,
    jlong frame_id, jlong capture_ts_us, jint width, jint height, jint codec_flag, jboolean is_key_frame,
    jbyteArray data, jint data_len, jintArray out_count
) {
    if (!ensure_ffi_loaded() || sender == 0 || !data || data_len < 0 || !out_count) return ID_FFI_INVALID_ARGUMENT;
    IdVideoFrameMeta meta;
    memset(&meta, 0, sizeof(meta));
    meta.frame_id = (uint64_t) frame_id;
    meta.capture_timestamp_us = (uint64_t) capture_ts_us;
    meta.width = (uint16_t) width;
    meta.height = (uint16_t) height;
    meta.codec_flag = (uint8_t) codec_flag;
    meta.is_key_frame = is_key_frame ? 1 : 0;

    jbyte *bytes = (*env)->GetByteArrayElements(env, data, NULL);
    if (!bytes) return ID_FFI_INTERNAL_ERROR;
    uint32_t cnt = 0;
    IdFfiStatus st = g_api.media_sender_submit_frame(
        (IdMediaSender *)(uintptr_t) sender, &meta, (const uint8_t *) bytes, (size_t) data_len, &cnt
    );
    (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
    jint c = (jint) cnt;
    (*env)->SetIntArrayRegion(env, out_count, 0, 1, &c);
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeMediaSenderOnControl)(
    JNIEnv *env, jclass clazz, jlong sender, jbyteArray data, jint data_len, jbooleanArray out_kfr
) {
    if (!ensure_ffi_loaded() || sender == 0 || !data || data_len < 0 || !out_kfr) return ID_FFI_INVALID_ARGUMENT;
    jbyte *bytes = (*env)->GetByteArrayElements(env, data, NULL);
    if (!bytes) return ID_FFI_INTERNAL_ERROR;
    uint8_t kfr = 0;
    IdFfiStatus st = g_api.media_sender_on_control(
        (IdMediaSender *)(uintptr_t) sender, (const uint8_t *) bytes, (size_t) data_len, &kfr
    );
    (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
    jboolean b = kfr != 0 ? JNI_TRUE : JNI_FALSE;
    (*env)->SetBooleanArrayRegion(env, out_kfr, 0, 1, &b);
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeMediaSenderPopDatagram)(
    JNIEnv *env, jclass clazz, jlong sender, jbyteArray out_buf, jintArray out_written
) {
    if (!ensure_ffi_loaded() || sender == 0 || !out_buf || !out_written) return ID_FFI_INVALID_ARGUMENT;
    jsize cap = (*env)->GetArrayLength(env, out_buf);
    jbyte *bytes = (*env)->GetByteArrayElements(env, out_buf, NULL);
    if (!bytes) return ID_FFI_INTERNAL_ERROR;
    size_t written = 0;
    IdFfiStatus st = g_api.media_sender_pop_datagram(
        (IdMediaSender *)(uintptr_t) sender, (uint8_t *) bytes, (size_t) cap, &written
    );
    (*env)->ReleaseByteArrayElements(env, out_buf, bytes, st == ID_FFI_OK ? 0 : JNI_ABORT);
    jint w = (jint) written;
    (*env)->SetIntArrayRegion(env, out_written, 0, 1, &w);
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeMediaSenderUpdateMetrics)(
    JNIEnv *env, jclass clazz, jlong sender,
    jlong rtt_us, jint loss_ppm, jint est_bw_kbps,
    jintArray out_ints, jfloatArray out_float
) {
    if (!ensure_ffi_loaded() || sender == 0 || !out_ints || !out_float) return ID_FFI_INVALID_ARGUMENT;
    IdMediaEncodingTarget t;
    memset(&t, 0, sizeof(t));
    IdFfiStatus st = g_api.media_sender_update_metrics(
        (IdMediaSender *)(uintptr_t) sender, (uint64_t) rtt_us, (uint32_t) loss_ppm, (uint32_t) est_bw_kbps, &t
    );
    if (st == ID_FFI_OK) write_media_target(env, out_ints, out_float, &t);
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeMediaSenderSetFecSuppressed)(
    JNIEnv *env, jclass clazz, jlong sender, jboolean suppressed
) {
    if (!ensure_ffi_loaded() || sender == 0) return ID_FFI_INVALID_ARGUMENT;
    return (jint) g_api.media_sender_set_fec_suppressed((IdMediaSender *)(uintptr_t) sender, suppressed ? 1 : 0);
}

JNIEXPORT jint JNICALL JNI_FN(nativeMediaSenderGetStats)(
    JNIEnv *env, jclass clazz, jlong sender, jlongArray out_stats
) {
    if (!ensure_ffi_loaded() || sender == 0 || !out_stats) return ID_FFI_INVALID_ARGUMENT;
    IdMediaPipelineStats s;
    memset(&s, 0, sizeof(s));
    IdFfiStatus st = g_api.media_sender_get_stats((IdMediaSender *)(uintptr_t) sender, &s);
    if (st == ID_FFI_OK) write_pipeline_stats_to_jlong(env, out_stats, &s);
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeMediaSenderGetTarget)(
    JNIEnv *env, jclass clazz, jlong sender, jintArray out_ints, jfloatArray out_float
) {
    if (!ensure_ffi_loaded() || sender == 0 || !out_ints || !out_float) return ID_FFI_INVALID_ARGUMENT;
    IdMediaEncodingTarget t;
    memset(&t, 0, sizeof(t));
    IdFfiStatus st = g_api.media_sender_get_target((IdMediaSender *)(uintptr_t) sender, &t);
    if (st == ID_FFI_OK) write_media_target(env, out_ints, out_float, &t);
    return (jint) st;
}

/* --- Pure-Byte Media Receiver --- */

JNIEXPORT jlong JNICALL JNI_FN(nativeMediaReceiverCreate)(
    JNIEnv *env, jclass clazz, jint max_datagram_size, jboolean enable_nack
) {
    if (!ensure_ffi_loaded()) return 0;
    return (jlong)(uintptr_t) g_api.media_receiver_create(
        (uint32_t) max_datagram_size, enable_nack ? 1 : 0
    );
}

JNIEXPORT void JNICALL JNI_FN(nativeMediaReceiverDestroy)(JNIEnv *env, jclass clazz, jlong receiver) {
    if (!ensure_ffi_loaded() || receiver == 0) return;
    g_api.media_receiver_destroy((IdMediaReceiver *)(uintptr_t) receiver);
}

JNIEXPORT jint JNICALL JNI_FN(nativeMediaReceiverOnDatagram)(
    JNIEnv *env, jclass clazz, jlong receiver, jbyteArray data, jint data_len, jlong estimated_rtt_us
) {
    if (!ensure_ffi_loaded() || receiver == 0 || !data || data_len < 0) return ID_FFI_INVALID_ARGUMENT;
    jbyte *bytes = (*env)->GetByteArrayElements(env, data, NULL);
    if (!bytes) return ID_FFI_INTERNAL_ERROR;
    IdFfiStatus st = g_api.media_receiver_on_datagram(
        (IdMediaReceiver *)(uintptr_t) receiver, (const uint8_t *) bytes, (size_t) data_len, (uint64_t) estimated_rtt_us
    );
    (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeMediaReceiverPoll)(
    JNIEnv *env, jclass clazz, jlong receiver,
    jlong estimated_rtt_us, jboolean build_feedback, jlong min_rtt_us
) {
    if (!ensure_ffi_loaded() || receiver == 0) return ID_FFI_INVALID_ARGUMENT;
    return (jint) g_api.media_receiver_poll(
        (IdMediaReceiver *)(uintptr_t) receiver,
        (uint64_t) estimated_rtt_us,
        build_feedback ? 1 : 0,
        (uint64_t) min_rtt_us
    );
}

JNIEXPORT jint JNICALL JNI_FN(nativeMediaReceiverPopFrame)(
    JNIEnv *env, jclass clazz, jlong receiver,
    jlongArray out_meta, jbyteArray out_buf, jintArray out_written
) {
    if (!ensure_ffi_loaded() || receiver == 0 || !out_meta || !out_buf || !out_written) return ID_FFI_INVALID_ARGUMENT;
    jsize cap = (*env)->GetArrayLength(env, out_buf);
    jbyte *bytes = (*env)->GetByteArrayElements(env, out_buf, NULL);
    if (!bytes) return ID_FFI_INTERNAL_ERROR;

    IdVideoFrameMeta meta;
    memset(&meta, 0, sizeof(meta));
    size_t written = 0;
    IdFfiStatus st = g_api.media_receiver_pop_frame(
        (IdMediaReceiver *)(uintptr_t) receiver, &meta, (uint8_t *) bytes, (size_t) cap, &written
    );
    (*env)->ReleaseByteArrayElements(env, out_buf, bytes, st == ID_FFI_OK ? 0 : JNI_ABORT);

    jint w = (jint) written;
    (*env)->SetIntArrayRegion(env, out_written, 0, 1, &w);
    if (st == ID_FFI_OK) write_video_meta_to_jlong(env, out_meta, &meta);
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeMediaReceiverPopControl)(
    JNIEnv *env, jclass clazz, jlong receiver, jbyteArray out_buf, jintArray out_written
) {
    if (!ensure_ffi_loaded() || receiver == 0 || !out_buf || !out_written) return ID_FFI_INVALID_ARGUMENT;
    jsize cap = (*env)->GetArrayLength(env, out_buf);
    jbyte *bytes = (*env)->GetByteArrayElements(env, out_buf, NULL);
    if (!bytes) return ID_FFI_INTERNAL_ERROR;
    size_t written = 0;
    IdFfiStatus st = g_api.media_receiver_pop_control(
        (IdMediaReceiver *)(uintptr_t) receiver, (uint8_t *) bytes, (size_t) cap, &written
    );
    (*env)->ReleaseByteArrayElements(env, out_buf, bytes, st == ID_FFI_OK ? 0 : JNI_ABORT);
    jint w = (jint) written;
    (*env)->SetIntArrayRegion(env, out_written, 0, 1, &w);
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeMediaReceiverGetStats)(
    JNIEnv *env, jclass clazz, jlong receiver, jlongArray out_stats
) {
    if (!ensure_ffi_loaded() || receiver == 0 || !out_stats) return ID_FFI_INVALID_ARGUMENT;
    IdMediaPipelineStats s;
    memset(&s, 0, sizeof(s));
    IdFfiStatus st = g_api.media_receiver_get_stats((IdMediaReceiver *)(uintptr_t) receiver, &s);
    if (st == ID_FFI_OK) write_pipeline_stats_to_jlong(env, out_stats, &s);
    return (jint) st;
}

/* --- Unified Multi-Path Route Coordinator --- */

JNIEXPORT jlong JNICALL JNI_FN(nativeRouteCoordinatorCreate)(
    JNIEnv *env, jclass clazz,
    jint initial_path, jboolean has_policy,
    jlong min_tp_kbps, jdouble min_tp_ratio, jdouble max_loss,
    jdouble max_jitter_ms, jdouble min_score_imp, jlong cooldown_ms
) {
    if (!ensure_ffi_loaded()) return 0;
    if (has_policy) {
        IdRouteUpgradePolicy p;
        p.min_throughput_kbps = (uint64_t) min_tp_kbps;
        p.min_throughput_ratio_vs_active = min_tp_ratio;
        p.max_packet_loss_rate = max_loss;
        p.max_jitter_ms = max_jitter_ms;
        p.min_score_improvement = min_score_imp;
        p.upgrade_cooldown_ms = (uint64_t) cooldown_ms;
        return (jlong)(uintptr_t) g_api.route_coordinator_create((uint8_t) initial_path, &p);
    }
    return (jlong)(uintptr_t) g_api.route_coordinator_create((uint8_t) initial_path, NULL);
}

JNIEXPORT void JNICALL JNI_FN(nativeRouteCoordinatorDestroy)(JNIEnv *env, jclass clazz, jlong coord) {
    if (!ensure_ffi_loaded() || coord == 0) return;
    g_api.route_coordinator_destroy((IdRouteCoordinator *)(uintptr_t) coord);
}

JNIEXPORT jint JNICALL JNI_FN(nativeRouteCoordinatorGetState)(
    JNIEnv *env, jclass clazz, jlong coord, jlongArray out_gen, jintArray out_path
) {
    if (!ensure_ffi_loaded() || coord == 0 || !out_gen || !out_path) return ID_FFI_INVALID_ARGUMENT;
    uint64_t gen = 0;
    uint8_t path = 0;
    IdFfiStatus st = g_api.route_coordinator_get_state((IdRouteCoordinator *)(uintptr_t) coord, &gen, &path);
    if (st == ID_FFI_OK) {
        jlong g = (jlong) gen;
        jint p = (jint) path;
        (*env)->SetLongArrayRegion(env, out_gen, 0, 1, &g);
        (*env)->SetIntArrayRegion(env, out_path, 0, 1, &p);
    }
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeRouteCoordinatorUpdateActiveMetrics)(
    JNIEnv *env, jclass clazz, jlong coord,
    jdouble rtt_ms, jdouble jitter_ms, jdouble loss_rate, jlong tp_kbps
) {
    if (!ensure_ffi_loaded() || coord == 0) return ID_FFI_INVALID_ARGUMENT;
    IdPathMetrics m;
    m.rtt_ms = rtt_ms;
    m.jitter_ms = jitter_ms;
    m.packet_loss_rate = loss_rate;
    m.throughput_kbps = (uint64_t) tp_kbps;
    return (jint) g_api.route_coordinator_update_active_metrics((IdRouteCoordinator *)(uintptr_t) coord, &m);
}

JNIEXPORT jint JNICALL JNI_FN(nativeRouteCoordinatorBeginShadowProbe)(
    JNIEnv *env, jclass clazz, jlong coord, jint candidate_path, jlongArray out_probe_gen
) {
    if (!ensure_ffi_loaded() || coord == 0 || !out_probe_gen) return ID_FFI_INVALID_ARGUMENT;
    uint64_t pgen = 0;
    IdFfiStatus st = g_api.route_coordinator_begin_shadow_probe(
        (IdRouteCoordinator *)(uintptr_t) coord, (uint8_t) candidate_path, &pgen
    );
    if (st == ID_FFI_OK) {
        jlong g = (jlong) pgen;
        (*env)->SetLongArrayRegion(env, out_probe_gen, 0, 1, &g);
    }
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeRouteCoordinatorTryCommitUpgrade)(
    JNIEnv *env, jclass clazz, jlong coord,
    jlong probe_gen, jint candidate_path,
    jdouble rtt_ms, jdouble jitter_ms, jdouble loss_rate, jlong tp_kbps,
    jintArray out_ints, jlongArray out_gen, jdoubleArray out_scores
) {
    if (!ensure_ffi_loaded() || coord == 0 || !out_ints || !out_gen || !out_scores) return ID_FFI_INVALID_ARGUMENT;
    IdPathMetrics m;
    m.rtt_ms = rtt_ms;
    m.jitter_ms = jitter_ms;
    m.packet_loss_rate = loss_rate;
    m.throughput_kbps = (uint64_t) tp_kbps;

    IdRouteSwitchDecision d;
    memset(&d, 0, sizeof(d));
    IdFfiStatus st = g_api.route_coordinator_try_commit_upgrade(
        (IdRouteCoordinator *)(uintptr_t) coord, (uint64_t) probe_gen, (uint8_t) candidate_path, &m, &d
    );
    if (st == ID_FFI_OK) {
        jint ivals[3] = { (jint) d.outcome, (jint) d.reject_reason, (jint) d.new_path };
        jlong gval = (jlong) d.new_generation;
        jdouble svals[2] = { d.active_score, d.candidate_score };
        (*env)->SetIntArrayRegion(env, out_ints, 0, 3, ivals);
        (*env)->SetLongArrayRegion(env, out_gen, 0, 1, &gval);
        (*env)->SetDoubleArrayRegion(env, out_scores, 0, 2, svals);
    }
    return (jint) st;
}

JNIEXPORT jint JNICALL JNI_FN(nativeRouteCoordinatorForceFailover)(
    JNIEnv *env, jclass clazz, jlong coord, jint fallback_path, jlongArray out_new_gen
) {
    if (!ensure_ffi_loaded() || coord == 0 || !out_new_gen) return ID_FFI_INVALID_ARGUMENT;
    uint64_t ngen = 0;
    IdFfiStatus st = g_api.route_coordinator_force_failover(
        (IdRouteCoordinator *)(uintptr_t) coord, (uint8_t) fallback_path, &ngen
    );
    if (st == ID_FFI_OK) {
        jlong g = (jlong) ngen;
        (*env)->SetLongArrayRegion(env, out_new_gen, 0, 1, &g);
    }
    return (jint) st;
}
