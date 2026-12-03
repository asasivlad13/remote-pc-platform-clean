import { useEffect, useRef, useState } from "react";
import type { RefObject } from "react";
import type { PcDetailsResponse } from "../pcs/pcTypes";
import type { WebRtcEnvelope } from "./useRemoteSocket";

type VideoStatus =
    | "idle"
    | "connecting"
    | "signalling_connected"
    | "producer_search"
    | "session_starting"
    | "offer_received"
    | "track_received"
    | "playing"
    | "connected"
    | "reconnecting"
    | "error"
    | "closed";

type UseGStreamerWebRtcParams = {
    pc: PcDetailsResponse | null;
    pcId: number;
    pcName: string;
    watchAccepted?: boolean;
    sendWebRtcMessage?: (payload:
                             | { type: "webrtc_signal_open"; pcId: number }
                             | { type: "webrtc_signal_send"; connectionId: string; signal: Record<string, unknown> }
                             | { type: "webrtc_signal_close"; connectionId: string }) => void;
    subscribeSignalling?: (listener: (message: WebRtcEnvelope) => void) => () => void;
};

type UseGStreamerWebRtcResult = {
    videoRef: RefObject<HTMLVideoElement | null>;
    videoStatus: VideoStatus;
    signallingUrl: string | null;
    videoError: string;
    fps: number | null;
    latencyMs: number | null;
};

type ProducerInfo = {
    id?: string;
    peerId?: string;
    meta?: {
        name?: string;
        [key: string]: unknown;
    };
    [key: string]: unknown;
};

type SignalMessage = {
    type?: string;
    peerId?: string;
    producers?: ProducerInfo[];
    sessionId?: string;
    sdp?: {
        type: RTCSdpType;
        sdp: string;
    };
    ice?: {
        candidate?: string;
        sdpMLineIndex?: number;
    };
    message?: string;
    [key: string]: unknown;
};

export function useGStreamerWebRtc({
                                       pc,
                                       pcId,
                                       pcName,
                                       watchAccepted,
                                       sendWebRtcMessage,
                                       subscribeSignalling,
                                   }: UseGStreamerWebRtcParams): UseGStreamerWebRtcResult {
    const videoRef = useRef<HTMLVideoElement | null>(null);

    const [videoStatus, setVideoStatus] = useState<VideoStatus>("idle");
    const [signallingUrl, setSignallingUrl] = useState<string | null>(null);
    const [videoError, setVideoError] = useState("");
    const [fps, setFps] = useState<number | null>(null);
    const [latencyMs, setLatencyMs] = useState<number | null>(null);

    useEffect(() => {
        if (!pc || !pc.webrtcUrl || !pc.streamName) {
            setVideoStatus("idle");
            setSignallingUrl(null);
            setVideoError("");
            setFps(null);
            setLatencyMs(null);
            return;
        }

        let disposed = false;

        let peerConnection: RTCPeerConnection | null = null;
        let bridgeId: string | null = null;
        let unsubscribeBridge: (() => void) | null = null;


        let listRetryTimer: number | null = null;
        let sessionRetryTimer: number | null = null;
        let reconnectTimer: number | null = null;
        let fpsTimer: number | null = null;
        let disconnectTimer: number | null = null;
        let setupTimer: number | null = null;
        let detachPlayingListener: (() => void) | null = null;

        let currentSessionId: string | null = null;
        let targetProducerPeerId: string | null = null;
        let offerReceived = false;
        let lastTotalFrames = 0;

        const streamName = pc.streamName;
        const nextSignallingUrl = "backend:/ws/client";

        setSignallingUrl(nextSignallingUrl);
        setVideoError("");
        setVideoStatus("connecting");
        setFps(null);
        setLatencyMs(null);

        function safeSend(payload: unknown) {
            if (!bridgeId || !sendWebRtcMessage || !payload || typeof payload !== "object") return;

            try {
                sendWebRtcMessage({
                    type: "webrtc_signal_send",
                    connectionId: bridgeId,
                    signal: payload as Record<string, unknown>,
                });
            } catch (error) {
                console.warn("Backend signalling send failed", error);
            }
        }

        function stopProducerDiscoveryLoop() {
            if (listRetryTimer !== null) {
                window.clearInterval(listRetryTimer);
                listRetryTimer = null;
            }
        }

        function stopSessionRetryLoop() {
            if (sessionRetryTimer !== null) {
                window.clearInterval(sessionRetryTimer);
                sessionRetryTimer = null;
            }
        }

        function stopFpsCounter() {
            if (fpsTimer !== null) {
                window.clearInterval(fpsTimer);
                fpsTimer = null;
            }

            setFps(null);
            setLatencyMs(null);
            lastTotalFrames = 0;
        }

        function startProducerDiscoveryLoop() {
            stopProducerDiscoveryLoop();

            listRetryTimer = window.setInterval(() => {
                if (!bridgeId) {
                    return;
                }

                if (targetProducerPeerId) {
                    return;
                }

                safeSend({ type: "list" });
            }, 1500);
        }

        function startSessionRetryLoop() {
            stopSessionRetryLoop();

            sessionRetryTimer = window.setInterval(() => {
                if (!bridgeId) {
                    return;
                }

                if (!targetProducerPeerId) {
                    return;
                }

                if (currentSessionId || offerReceived) {
                    return;
                }

                safeSend({
                    type: "startSession",
                    peerId: targetProducerPeerId,
                });
            }, 2000);
        }

        function startFpsCounter() {
            if (fpsTimer !== null) {
                return;
            }

            const video = videoRef.current;

            if (!video) {
                return;
            }

            try {
                lastTotalFrames = video.getVideoPlaybackQuality().totalVideoFrames;
            } catch {
                lastTotalFrames = 0;
            }

            fpsTimer = window.setInterval(() => {
                const currentVideo = videoRef.current;

                if (!currentVideo) {
                    return;
                }

                void collectVideoMetrics(currentVideo);
            }, 1000);
        }

        async function collectVideoMetrics(currentVideo: HTMLVideoElement) {
            let nextFps: number | null = null;
            let nextLatencyMs: number | null = null;

            try {
                const quality = currentVideo.getVideoPlaybackQuality();
                const currentFrames = quality.totalVideoFrames;

                nextFps = Math.max(0, currentFrames - lastTotalFrames);
                lastTotalFrames = currentFrames;
                setFps(nextFps);
            } catch {
                setFps(null);
            }

            try {
                if (peerConnection) {
                    const stats = await peerConnection.getStats();

                    stats.forEach((report) => {
                        const candidatePair = report as RTCIceCandidatePairStats & {
                            selected?: boolean;
                        };

                        if (
                            report.type === "candidate-pair" &&
                            (candidatePair.selected === true || candidatePair.state === "succeeded") &&
                            typeof candidatePair.currentRoundTripTime === "number" &&
                            candidatePair.currentRoundTripTime > 0
                        ) {
                            nextLatencyMs = Math.round(candidatePair.currentRoundTripTime * 1000);
                        }

                        const remoteInbound = report as RTCStats & { roundTripTime?: number };

                        if (
                            report.type === "remote-inbound-rtp" &&
                            typeof remoteInbound.roundTripTime === "number" &&
                            remoteInbound.roundTripTime > 0
                        ) {
                            nextLatencyMs = Math.round(remoteInbound.roundTripTime * 1000);
                        }
                    });
                }
            } catch {
                nextLatencyMs = null;
            }

            setLatencyMs(nextLatencyMs);

            window.dispatchEvent(
                new CustomEvent("remote-video-metrics", {
                    detail: {
                        pcId,
                        pcName,
                        fps: nextFps,
                        latency: nextLatencyMs,
                    },
                }),
            );
        }

        function stopDisconnectTimer() {
            if (disconnectTimer !== null) {
                window.clearTimeout(disconnectTimer);
                disconnectTimer = null;
            }
        }

        function stopSetupTimer() {
            if (setupTimer !== null) {
                window.clearTimeout(setupTimer);
                setupTimer = null;
            }
        }

        function cleanupCurrentConnection() {
            stopDisconnectTimer();
            stopSetupTimer();

            detachPlayingListener?.();
            detachPlayingListener = null;
            if (bridgeId && sendWebRtcMessage) {
                try { sendWebRtcMessage({ type: "webrtc_signal_close", connectionId: bridgeId }); } catch { /* socket already closed */ }
            }
            bridgeId = null;
            unsubscribeBridge?.();
            unsubscribeBridge = null;
            stopProducerDiscoveryLoop();
            stopSessionRetryLoop();
            stopFpsCounter();

            if (peerConnection) {
                peerConnection.ontrack = null;
                peerConnection.onicecandidate = null;
                peerConnection.onconnectionstatechange = null;

                try {
                    peerConnection.close();
                } catch {
                    // ignore
                }

                peerConnection = null;
            }

            const video = videoRef.current;

            if (video) {
                video.srcObject = null;
            }

            currentSessionId = null;
            targetProducerPeerId = null;
            offerReceived = false;
        }

        function scheduleReconnect(message?: string) {
            if (disposed) {
                return;
            }

            if (reconnectTimer !== null) {
                return;
            }

            cleanupCurrentConnection();

            if (message) {
                setVideoError(message);
            }

            setVideoStatus("reconnecting");

            reconnectTimer = window.setTimeout(() => {
                reconnectTimer = null;

                if (!disposed) {
                    connectVideo();
                }
            }, 1800);
        }

        async function handleSignalMessage(data: SignalMessage) {
            if (disposed) {
                return;
            }

            if (data.type === "welcome" && data.peerId) {
                safeSend({
                    type: "setPeerStatus",
                    roles: ["listener", "consumer"],
                    meta: {
                        name: "watch-client",
                        pcId: String(pcId),
                        pcName,
                        platform: navigator.platform,
                        browser: navigator.userAgent,
                    },
                });

                safeSend({ type: "list" });
                startProducerDiscoveryLoop();
                setVideoStatus("producer_search");
                return;
            }

            if (data.type === "list" && Array.isArray(data.producers)) {
                const producer = data.producers.find((item) => {
                    const meta = item.meta || {};

                    return (
                        meta.name === streamName ||
                        item.id === streamName ||
                        item.peerId === streamName
                    );
                });

                if (!producer) {
                    setVideoStatus("producer_search");
                    return;
                }

                targetProducerPeerId = producer.peerId || producer.id || null;

                if (!targetProducerPeerId) {
                    setVideoError("Producer найден, но peerId отсутствует");
                    setVideoStatus("error");
                    return;
                }

                stopProducerDiscoveryLoop();

                safeSend({
                    type: "startSession",
                    peerId: targetProducerPeerId,
                });

                startSessionRetryLoop();
                setVideoStatus("session_starting");
                return;
            }

            if (data.type === "sessionStarted") {
                currentSessionId = data.sessionId || null;
                stopSessionRetryLoop();
                return;
            }

            if (data.type === "peer") {
                if (data.sessionId) {
                    currentSessionId = data.sessionId;
                }

                if (data.sdp && data.sdp.type === "offer") {
                    const connection = peerConnection;

                    if (!connection) {
                        return;
                    }

                    const isCurrent = () =>
                        !disposed && peerConnection === connection;

                    offerReceived = true;
                    stopSessionRetryLoop();
                    setVideoStatus("offer_received");

                    await connection.setRemoteDescription(
                        new RTCSessionDescription({
                            type: "offer",
                            sdp: data.sdp.sdp,
                        }),
                    );

                    if (!isCurrent()) return;

                    const answer = await connection.createAnswer();

                    if (!isCurrent()) return;

                    await connection.setLocalDescription(answer);

                    if (!isCurrent()) return;

                    safeSend({
                        type: "peer",
                        sessionId: currentSessionId,
                        sdp: {
                            type: "answer",
                            sdp: answer.sdp,
                        },
                    });

                    return;
                }

                if (data.ice && typeof data.ice.sdpMLineIndex !== "undefined") {
                    const candidate = data.ice.candidate;

                    if (!candidate || candidate.trim() === "") {
                        return;
                    }

                    try {
                        await peerConnection?.addIceCandidate(
                            new RTCIceCandidate({
                                candidate,
                                sdpMLineIndex: data.ice.sdpMLineIndex,
                            }),
                        );
                    } catch (e) {
                        console.warn("ICE add failed:", e);
                    }

                    return;
                }
            }

            if (data.type === "endSession") {
                scheduleReconnect("Трансляция переподключается...");
                return;
            }

            if (data.type === "error") {
                setVideoError(data.message || "Ошибка GStreamer signalling");
                setVideoStatus("error");
            }
        }

        function connectVideo() {
            if (disposed) {
                return;
            }

            cleanupCurrentConnection();

            setVideoStatus("connecting");
            setVideoError("");

            if (!watchAccepted || !sendWebRtcMessage || !subscribeSignalling) {
                setVideoStatus("closed");
                return;
            }

            peerConnection = new RTCPeerConnection({
                iceServers: [
                    {
                        urls: "stun:stun.l.google.com:19302",
                    },
                ],
            });

            const connection = peerConnection;

            const isCurrentConnection = () =>
                !disposed && peerConnection === connection;

            connection.ontrack = async (event) => {
                const video = videoRef.current;

                if (!video || !isCurrentConnection()) {
                    return;
                }

                const stream =
                    event.streams && event.streams.length > 0
                        ? event.streams[0]
                        : new MediaStream([event.track]);

                const isCurrentPlayback = () =>
                    isCurrentConnection() &&
                    videoRef.current === video &&
                    video.srcObject === stream;

                function markPlaying() {
                    if (!isCurrentPlayback()) {
                        return;
                    }

                    stopSetupTimer();
                    setVideoError("");
                    setVideoStatus("playing");
                    startFpsCounter();
                }

                detachPlayingListener?.();

                video.addEventListener("playing", markPlaying);

                detachPlayingListener = () => {
                    video.removeEventListener("playing", markPlaying);
                };

                video.muted = true;
                video.defaultMuted = true;
                video.autoplay = true;
                video.playsInline = true;

                if (video.srcObject !== stream) {
                    video.srcObject = stream;
                }

                setVideoStatus("track_received");

                try {
                    await video.play();

                    if (isCurrentPlayback()) {
                        markPlaying();
                    }
                } catch (error) {
                    if (!isCurrentPlayback()) {
                        return;
                    }

                    if (error instanceof DOMException) {
                        if (error.name === "AbortError") {
                            return;
                        }

                        if (error.name === "NotAllowedError") {
                            stopSetupTimer();
                            setVideoError("Браузер заблокировал автоматическое воспроизведение");
                            setVideoStatus("error");
                            return;
                        }
                    }

                    console.warn("WebRTC video playback failed", error);

                    scheduleReconnect(
                        "Не удалось воспроизвести видеопоток. Переподключение..."
                    );
                }
            };

            connection.onicecandidate = (event) => {
                if (!isCurrentConnection() || !bridgeId || !currentSessionId) {
                    return;
                }

                safeSend({
                    type: "peer",
                    sessionId: currentSessionId,
                    ice: event.candidate
                        ? {
                            candidate: event.candidate.candidate,
                            sdpMLineIndex: event.candidate.sdpMLineIndex,
                        }
                        : {
                            candidate: "",
                            sdpMLineIndex: 0,
                        },
                });
            };

            connection.onconnectionstatechange = () => {
                if (!isCurrentConnection()) {
                    return;
                }

                const state = connection.connectionState;

                if (state === "connected") {
                    stopDisconnectTimer();
                    return;
                }

                if (state === "failed") {
                    scheduleReconnect("Трансляция переподключается...");
                    return;
                }

                if (state === "disconnected" && disconnectTimer === null) {
                    disconnectTimer = window.setTimeout(() => {
                        disconnectTimer = null;

                        if (
                            isCurrentConnection() &&
                            connection.connectionState !== "connected"
                        ) {
                            scheduleReconnect("Трансляция переподключается...");
                        }
                    }, 8000);
                }
            };

            unsubscribeBridge = subscribeSignalling((envelope) => {
                if (!isCurrentConnection()) return;

                if (envelope.type === "webrtc_signal_opened" && envelope.pcId === pcId && envelope.connectionId) {
                    if (bridgeId) return;

                    bridgeId = envelope.connectionId;
                    setVideoStatus("signalling_connected");
                } else if (envelope.type === "webrtc_signal" && envelope.connectionId === bridgeId) {
                    if (envelope.signal) {
                        void handleSignalMessage(envelope.signal as SignalMessage).catch((error) => {
                            if (!isCurrentConnection()) return;

                            console.error("GStreamer signalling failed", error);
                            scheduleReconnect("Ошибка обработки WebRTC signalling");
                        });
                    } else if (envelope.event === "closed" || envelope.event === "error") {
                        scheduleReconnect("Локальный signalling отключён");
                    }
                } else if (envelope.type === "webrtc_signal_denied") {
                    scheduleReconnect(envelope.message || "Доступ к signalling отклонён");
                }
            });

            setupTimer = window.setTimeout(() => {
                setupTimer = null;

                if (isCurrentConnection()) {
                    scheduleReconnect(
                        "Превышено время ожидания видеопотока. Переподключение..."
                    );
                }
            }, 30000);

            try {
                sendWebRtcMessage({ type: "webrtc_signal_open", pcId });
            } catch {
                scheduleReconnect("Ожидание авторизации просмотра...");
            }
        }

        connectVideo();

        return () => {
            disposed = true;

            if (reconnectTimer !== null) {
                window.clearTimeout(reconnectTimer);
                reconnectTimer = null;
            }

            cleanupCurrentConnection();
        };
    }, [pc, pcId, pcName, watchAccepted, sendWebRtcMessage, subscribeSignalling]);

    return {
        videoRef,
        videoStatus,
        signallingUrl,
        videoError,
        fps,
        latencyMs,
    };
}
