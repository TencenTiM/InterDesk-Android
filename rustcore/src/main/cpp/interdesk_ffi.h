/*
 * InterDesk Cross-Platform Thin C ABI Header (interdesk_ffi.h)
 * InterDesk 跨平台薄 C ABI 头文件（与 crates/interdesk-ffi/src/lib.rs 100% 同步）
 *
 * 适用宿主：
 *   - Windows C# (.NET 8/9 [LibraryImport("interdesk_ffi")])
 *   - macOS Swift (via module.modulemap / bridging header)
 *
 * 设计原则：
 *   严格“整帧 / 整消息级”边界，内部由 Rust 托管 Tokio 运行时与 QUIC 连接、
 *   视频分片重组及多路独立双向流，避免逐包跨语言回调开销。
 */

#ifndef INTERDESK_FFI_H
#define INTERDESK_FFI_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* =========================================================================
 * 不透明句柄类型 / Opaque Handle Types
 * ========================================================================= */

/** 托管异步运行时句柄（由 interdesk_runtime_create 创建） */
typedef struct IdRuntime IdRuntime;

/** QUIC 监听服务端句柄（由 interdesk_quic_server_start 创建） */
typedef struct IdQuicServer IdQuicServer;

/** QUIC 点对点会话句柄（由 accept 或 connect 创建） */
typedef struct IdQuicSession IdQuicSession;

/* =========================================================================
 * 状态码与枚举常量 / Status Codes & Enumerations
 * ========================================================================= */

/** FFI 返回状态码（对齐 Rust `IdFfiStatus`） */
typedef enum IdFfiStatus {
    ID_FFI_OK               =  0,
    ID_FFI_INVALID_ARGUMENT = -1,
    ID_FFI_BUFFER_TOO_SMALL = -2,
    ID_FFI_PROTOCOL_ERROR   = -3,
    ID_FFI_NOT_READY        = -4,
    ID_FFI_TIMEOUT          = -5,
    ID_FFI_DISCONNECTED     = -6,
    ID_FFI_INTERNAL_ERROR   = -7
} IdFfiStatus;

/** 协商传输路径类型（对齐 `TransportPathKind`，供 interdesk_negotiate_path 返回） */
typedef enum IdTransportPathKind {
    ID_PATH_QUIC_DIRECT      = 1,
    ID_PATH_QUIC_RELAY       = 2,
    ID_PATH_LEGACY_P2P_UDP   = 3,
    ID_PATH_LEGACY_UDP_RELAY = 4,
    ID_PATH_LEGACY_TCP_RELAY = 5
} IdTransportPathKind;

/** 多路双向流业务通道标识（对齐 `ChannelKind`） */
typedef enum IdChannelKind {
    ID_CHANNEL_CONTROL   = 1,
    ID_CHANNEL_CURSOR    = 2,
    ID_CHANNEL_CLIPBOARD = 3,
    ID_CHANNEL_FILE_V2   = 4,
    ID_CHANNEL_TERMINAL  = 5,
    ID_CHANNEL_AUDIO     = 6
} IdChannelKind;

/** 推荐的 SHA-256 十六进制指纹缓冲区最小长度（64 字符 + NUL 终止符） */
#define ID_FINGERPRINT_HEX_BUF_MIN 65

/* =========================================================================
 * 稳定 C ABI 结构体 / Stable C ABI Structs
 * ========================================================================= */

/** 跨端整帧视频元数据（对齐 Rust `#[repr(C)] IdVideoFrameMeta`） */
typedef struct IdVideoFrameMeta {
    uint64_t frame_id;
    uint64_t capture_timestamp_us;
    uint16_t width;
    uint16_t height;
    uint8_t  codec_flag;
    uint8_t  is_key_frame;
    uint8_t  reserved[2];
} IdVideoFrameMeta;

/** QUIC 路径实时统计信息（对齐 Rust `#[repr(C)] IdQuicStats`） */
typedef struct IdQuicStats {
    uint64_t rtt_us;
    uint64_t cwnd_bytes;
    uint64_t lost_packets;
    uint64_t sent_packets;
    uint64_t sent_bytes;
    uint64_t recv_bytes;
    uint32_t max_datagram_size;
    uint32_t reserved;
} IdQuicStats;

/** Rust 自适应控制器输出的编码目标建议（对齐 Rust `#[repr(C)] IdMediaEncodingTarget`） */
typedef struct IdMediaEncodingTarget {
    uint32_t target_bitrate_kbps;
    uint8_t  target_fps;
    uint8_t  request_idr;
    uint8_t  reserved[2];
    float    recommended_fec_ratio;
} IdMediaEncodingTarget;

/** 媒体传输管线（FEC / NACK / 重组）统计快照（对齐 Rust `#[repr(C)] IdMediaPipelineStats`） */
typedef struct IdMediaPipelineStats {
    uint64_t frames_submitted;
    uint64_t data_datagrams_sent;
    uint64_t fec_datagrams_sent;
    uint64_t retransmit_datagrams_sent;
    uint64_t nacks_received;
    uint64_t feedbacks_received;
    uint64_t key_frame_requests_received;
    uint64_t frames_delivered_direct;
    uint64_t frames_delivered_fec;
    uint64_t frames_delivered_nack;
    uint64_t frames_dropped;
    uint64_t nacks_sent;
    uint64_t key_frame_requests_sent;
} IdMediaPipelineStats;

/* =========================================================================
 * 基础与能力协商 / Versioning & Path Negotiation
 * ========================================================================= */

/** 返回协议主版本号，供宿主端快速校验 ABI 兼容性 */
uint16_t interdesk_protocol_version(void);

/**
 * 创建独立 Tokio 多线程运行时。
 * @return 成功返回非空句柄，失败返回 NULL。
 */
IdRuntime *interdesk_runtime_create(void);

/**
 * 销毁运行时句柄（允许传入 NULL）。
 * 注意：需在所有关联的 Server / Session 销毁后再销毁 Runtime。
 */
void interdesk_runtime_destroy(IdRuntime *rt);

/**
 * 根据双方能力位协商首选传输路径。
 * @param local_caps  本端 InternetClientCapabilities 位掩码
 * @param remote_caps 对端 InternetClientCapabilities 位掩码
 * @param allow_quic  非 0 表示允许 QUIC
 * @param allow_p2p   非 0 表示允许 P2P 直连
 * @return 对应 IdTransportPathKind 的 u8 值（1..=5）
 */
uint8_t interdesk_negotiate_path(
    uint32_t local_caps,
    uint32_t remote_caps,
    uint8_t  allow_quic,
    uint8_t  allow_p2p
);

/* =========================================================================
 * QUIC 服务端与客户端生命周期 / Server & Client Lifecycle
 * ========================================================================= */

/**
 * 启动 QUIC 服务端监听（自动生成设备自签 TLS 证书）。
 * @param rt             有效运行时句柄
 * @param bind_addr_utf8 监听地址，例如 "0.0.0.0:0" 或 "127.0.0.1:0"
 * @param out_port       可选，输出实际监听端口
 * @param out_fp_buf     可选，输出 64 位小写 hex SHA-256 指纹 + '\0'
 * @param fp_buf_len     out_fp_buf 容量，非空时需 >= 65
 * @return 成功返回服务端句柄，失败返回 NULL。
 */
IdQuicServer *interdesk_quic_server_start(
    IdRuntime  *rt,
    const char *bind_addr_utf8,
    uint16_t   *out_port,
    char       *out_fp_buf,
    size_t      fp_buf_len
);

/**
 * 等待并接受一个客户端 QUIC 会话。
 * @param rt         有效运行时句柄
 * @param server     有效服务端句柄
 * @param timeout_ms 超时毫秒数（0 表示无限等待）
 * @return 成功返回会话句柄，超时或失败返回 NULL。
 */
IdQuicSession *interdesk_quic_server_accept(
    IdRuntime    *rt,
    IdQuicServer *server,
    uint32_t      timeout_ms
);

/** 关闭并销毁服务端句柄（允许传入 NULL）。 */
void interdesk_quic_server_destroy(IdQuicServer *server);

/**
 * 连接到远端 QUIC 服务端并执行 SHA-256 指纹 Pinning 校验。
 * @param rt               有效运行时句柄
 * @param addr_utf8        对端地址，例如 "127.0.0.1:45678"
 * @param expected_fp_utf8 预期服务端证书的 64 位 hex SHA-256 指纹
 * @param timeout_ms       超时毫秒数（0 表示无限等待）
 * @return 成功返回会话句柄，指纹不匹配/超时/失败返回 NULL。
 */
IdQuicSession *interdesk_quic_connect(
    IdRuntime  *rt,
    const char *addr_utf8,
    const char *expected_fp_utf8,
    uint32_t    timeout_ms
);

/** 关闭并销毁会话句柄（允许传入 NULL）。 */
void interdesk_quic_session_destroy(IdQuicSession *session);

/* =========================================================================
 * 整帧视频 Datagram 与多路双向流收发 / Video Frame & Channel Messaging
 * ========================================================================= */

/**
 * 通过 QUIC Datagram 发送一整帧视频（小帧单包直发、大帧自动分片）。
 */
IdFfiStatus interdesk_quic_send_video_frame(
    IdQuicSession          *session,
    const IdVideoFrameMeta *meta_ptr,
    const uint8_t          *data_ptr,
    size_t                  data_len
);

/**
 * 非阻塞尝试读取下一整帧已重组完成的视频帧。
 * 若缓冲区不足返回 ID_FFI_BUFFER_TOO_SMALL，并将所需字节数写入 *out_written_len，
 * 帧数据保留在队头供宿主扩容后再次读取。
 */
IdFfiStatus interdesk_quic_try_recv_video_frame(
    IdQuicSession    *session,
    IdVideoFrameMeta *out_meta_ptr,
    uint8_t          *out_buf_ptr,
    size_t            buf_cap,
    size_t           *out_written_len
);

/**
 * 事件驱动等待读取下一整帧已重组完成的视频帧（Condvar 零轮询唤醒）。
 */
IdFfiStatus interdesk_quic_wait_video_frame(
    IdQuicSession    *session,
    uint32_t          timeout_ms,
    IdVideoFrameMeta *out_meta_ptr,
    uint8_t          *out_buf_ptr,
    size_t            buf_cap,
    size_t           *out_written_len
);

/**
 * 向指定业务通道（IdChannelKind）发送一条带长度前缀的整消息（通道间隔离无队头阻塞）。
 */
IdFfiStatus interdesk_quic_send_channel_msg(
    IdQuicSession *session,
    uint8_t        channel_kind,
    const uint8_t *data_ptr,
    size_t         data_len
);

/**
 * 非阻塞尝试读取下一条来自任意业务通道的整消息。
 * 若缓冲区不足返回 ID_FFI_BUFFER_TOO_SMALL，并将通道号与所需字节数写入出参，
 * 消息保留在队头供宿主扩容后再次读取。
 */
IdFfiStatus interdesk_quic_try_recv_channel_msg(
    IdQuicSession *session,
    uint8_t       *out_channel_kind,
    uint8_t       *out_buf_ptr,
    size_t         buf_cap,
    size_t        *out_written_len
);

/**
 * 事件驱动等待读取下一条来自任意业务通道的整消息（Condvar 零轮询唤醒）。
 */
IdFfiStatus interdesk_quic_wait_channel_msg(
    IdQuicSession *session,
    uint32_t       timeout_ms,
    uint8_t       *out_channel_kind,
    uint8_t       *out_buf_ptr,
    size_t         buf_cap,
    size_t        *out_written_len
);

/**
 * 获取当前 QUIC 会话的实时路径统计快照。
 */
IdFfiStatus interdesk_quic_get_stats(
    IdQuicSession *session,
    IdQuicStats   *out_stats_ptr
);

/**
 * 获取 Rust 自适应控制器输出的编码目标建议（目标码率 kbps、目标帧率、建议 FEC 比例与 IDR 标志）。
 */
IdFfiStatus interdesk_quic_get_media_target(
    IdQuicSession         *session,
    IdMediaEncodingTarget *out_target_ptr
);

/**
 * 获取当前 QUIC 会话媒体传输管线统计快照（发端数据/FEC/重传与收端直达/FEC自愈/NACK修复计数）。
 */
IdFfiStatus interdesk_quic_get_media_stats(
    IdQuicSession        *session,
    IdMediaPipelineStats *out_stats_ptr
);

/* =========================================================================
 * 纯字节无 IO 媒体传输管线 / Pure-Byte Media Transport Pipeline (FEC/NACK)
 * ========================================================================= */

typedef struct IdMediaSender   IdMediaSender;
typedef struct IdMediaReceiver IdMediaReceiver;

IdMediaSender *interdesk_media_sender_create(
    uint32_t max_datagram_size,
    uint8_t  enable_fec,
    uint8_t  enable_nack
);
void interdesk_media_sender_destroy(IdMediaSender *sender);

IdFfiStatus interdesk_media_sender_submit_frame(
    IdMediaSender          *sender,
    const IdVideoFrameMeta *meta_ptr,
    const uint8_t          *data_ptr,
    size_t                  data_len,
    uint32_t               *out_datagram_count
);

IdFfiStatus interdesk_media_sender_on_control(
    IdMediaSender *sender,
    const uint8_t *data_ptr,
    size_t         data_len,
    uint8_t       *out_key_frame_requested
);

IdFfiStatus interdesk_media_sender_pop_datagram(
    IdMediaSender *sender,
    uint8_t       *out_buf_ptr,
    size_t         buf_cap,
    size_t        *out_written_len
);

IdFfiStatus interdesk_media_sender_configure_secure_udp(
    IdMediaSender *sender,
    const uint8_t *session_id_16,
    int32_t        generation,
    const uint8_t *key_32,
    uint32_t       base_nonce_prefix,
    uint64_t       start_sequence
);

IdFfiStatus interdesk_media_sender_pop_encrypted_batch(
    IdMediaSender *sender,
    int32_t        frame_id,
    uint8_t        codec_flag,
    uint8_t        cursor_id,
    uint8_t       *out_buf_ptr,
    size_t         out_buf_cap,
    uint16_t      *out_packet_lens_ptr,
    size_t         max_packets,
    size_t        *out_packet_count,
    size_t        *out_total_bytes,
    uint64_t      *out_last_sequence
);

IdFfiStatus interdesk_media_sender_update_metrics(
    IdMediaSender         *sender,
    uint64_t               rtt_us,
    uint32_t               loss_rate_ppm,
    uint32_t               estimated_bandwidth_kbps,
    IdMediaEncodingTarget *out_target_ptr
);

IdFfiStatus interdesk_media_sender_set_fec_suppressed(
    IdMediaSender *sender,
    uint8_t        suppressed
);

IdFfiStatus interdesk_media_sender_get_stats(
    IdMediaSender        *sender,
    IdMediaPipelineStats *out_stats_ptr
);

IdFfiStatus interdesk_media_sender_get_target(
    IdMediaSender         *sender,
    IdMediaEncodingTarget *out_target_ptr
);

IdMediaReceiver *interdesk_media_receiver_create(
    uint32_t max_datagram_size,
    uint8_t  enable_nack
);
void interdesk_media_receiver_destroy(IdMediaReceiver *receiver);

IdFfiStatus interdesk_media_receiver_on_datagram(
    IdMediaReceiver *receiver,
    const uint8_t   *data_ptr,
    size_t           data_len,
    uint64_t         estimated_rtt_us
);

IdFfiStatus interdesk_media_receiver_poll(
    IdMediaReceiver *receiver,
    uint64_t         estimated_rtt_us,
    uint8_t          build_feedback,
    uint64_t         min_rtt_us
);

IdFfiStatus interdesk_media_receiver_pop_frame(
    IdMediaReceiver  *receiver,
    IdVideoFrameMeta *out_meta_ptr,
    uint8_t          *out_buf_ptr,
    size_t            buf_cap,
    size_t           *out_written_len
);

IdFfiStatus interdesk_media_receiver_pop_control(
    IdMediaReceiver *receiver,
    uint8_t         *out_buf_ptr,
    size_t           buf_cap,
    size_t          *out_written_len
);

IdFfiStatus interdesk_media_receiver_get_stats(
    IdMediaReceiver      *receiver,
    IdMediaPipelineStats *out_stats_ptr
);

/* =========================================================================
 * 跨端统一多路选路协调器 / Unified Multi-Path Route Coordinator
 * ========================================================================= */

typedef struct IdRouteCoordinator IdRouteCoordinator;

typedef enum IdRouteSwitchOutcome {
    ID_ROUTE_SWITCHED         = 1,
    ID_ROUTE_STALE_GENERATION = 2,
    ID_ROUTE_REJECTED         = 3
} IdRouteSwitchOutcome;

typedef enum IdRouteRejectReason {
    ID_ROUTE_REJECT_NONE                 = 0,
    ID_ROUTE_REJECT_SAME_PATH            = 1,
    ID_ROUTE_REJECT_THROUGHPUT_TOO_LOW   = 2,
    ID_ROUTE_REJECT_THROUGHPUT_REGRESS   = 3,
    ID_ROUTE_REJECT_LOSS_TOO_HIGH        = 4,
    ID_ROUTE_REJECT_JITTER_TOO_HIGH      = 5,
    ID_ROUTE_REJECT_INSUFFICIENT_GAIN    = 6,
    ID_ROUTE_REJECT_IN_COOLDOWN          = 7
} IdRouteRejectReason;

typedef struct IdPathMetrics {
    double   rtt_ms;
    double   jitter_ms;
    double   packet_loss_rate;
    uint64_t throughput_kbps;
} IdPathMetrics;

typedef struct IdRouteUpgradePolicy {
    uint64_t min_throughput_kbps;
    double   min_throughput_ratio_vs_active;
    double   max_packet_loss_rate;
    double   max_jitter_ms;
    double   min_score_improvement;
    uint64_t upgrade_cooldown_ms;
} IdRouteUpgradePolicy;

typedef struct IdRouteSwitchDecision {
    uint8_t  outcome;
    uint8_t  reject_reason;
    uint8_t  new_path;
    uint8_t  reserved[5];
    uint64_t new_generation;
    double   active_score;
    double   candidate_score;
} IdRouteSwitchDecision;

IdRouteCoordinator *interdesk_route_coordinator_create(
    uint8_t                     initial_path,
    const IdRouteUpgradePolicy *policy_ptr
);
void interdesk_route_coordinator_destroy(IdRouteCoordinator *coord);

IdFfiStatus interdesk_route_coordinator_get_state(
    IdRouteCoordinator *coord,
    uint64_t           *out_generation,
    uint8_t            *out_active_path
);

IdFfiStatus interdesk_route_coordinator_update_active_metrics(
    IdRouteCoordinator  *coord,
    const IdPathMetrics *metrics_ptr
);

IdFfiStatus interdesk_route_coordinator_begin_shadow_probe(
    IdRouteCoordinator *coord,
    uint8_t             candidate_path,
    uint64_t           *out_probe_generation
);

IdFfiStatus interdesk_route_coordinator_try_commit_upgrade(
    IdRouteCoordinator    *coord,
    uint64_t               probe_generation,
    uint8_t                candidate_path,
    const IdPathMetrics   *candidate_metrics_ptr,
    IdRouteSwitchDecision *out_decision_ptr
);

IdFfiStatus interdesk_route_coordinator_force_failover(
    IdRouteCoordinator *coord,
    uint8_t             fallback_path,
    uint64_t           *out_new_generation
);

#ifdef __cplusplus
}
#endif

#endif /* INTERDESK_FFI_H */
