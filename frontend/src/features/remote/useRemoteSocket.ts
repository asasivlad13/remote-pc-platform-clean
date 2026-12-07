import { useCallback, useEffect, useRef, useState } from "react";
import { createWatchAuthorization, getValidAccessToken } from "../auth/authSession";
import { useAuthStore } from "../auth/authStore";

type RemoteSocketStatus = "connecting" | "connected" | "disconnected" | "error";

type SendCommandPayload = {
    pcId: number;
    action: string;
    profile?: string;
    educationCode?: string;
    supportCode?: string;
    pcName?: string;
    [key: string]: unknown;
};

type SendSettingsPayload = {
    pcId: number;
    resolution: string;
    profile?: string;
    educationCode?: string;
    supportCode?: string;
    pcName?: string;
};

type SendPointerPayload = {
    pcId: number;
    x: number;
    y: number;
    relativeX: number;
    relativeY: number;
    screenWidth?: number;
    screenHeight?: number;
    profile?: string;
    educationCode?: string;
    supportCode?: string;
    pcName?: string;
};

type SendMouseButtonPayload = SendPointerPayload & {
    button: number;
};

type SendWheelPayload = SendPointerPayload & {
    deltaX?: number;
    deltaY?: number;
    delta?: number;
};

type SendKeyboardPayload = {
    pcId: number;
    key?: string;
    code?: string;
    keyCode?: number;
    ctrlKey?: boolean;
    altKey?: boolean;
    shiftKey?: boolean;
    metaKey?: boolean;
    ctrl?: boolean;
    alt?: boolean;
    shift?: boolean;
    profile?: string;
    educationCode?: string;
    supportCode?: string;
    pcName?: string;
};

type SendMetricsPayload = {
    pcId: number;
    fps?: number | null;
    latency?: number | null;
    mode?: string;
    profile?: string;
    educationCode?: string;
    supportCode?: string;
    pcName?: string;
};

type RemoteVideoMetricsEvent = CustomEvent<{
    pcId?: number;
    pcName?: string;
    fps?: number | null;
    latency?: number | null;
}>;


function getUsername(): string {
    return localStorage.getItem("username") || "unknown";
}

function getBackendWebSocketUrl(): string {
    const explicitUrl = import.meta.env.VITE_BACKEND_WS_URL as string | undefined;

    if (explicitUrl && explicitUrl.trim()) {
        const cleanUrl = explicitUrl.trim().replace(/\?token=.*$/i, "");
        return cleanUrl;
    }

    const protocol = window.location.protocol === "https:" ? "wss:" : "ws:";
    const hostname = window.location.hostname;

    return `${protocol}//${hostname}:8080/ws/client`;
}

function inferEducationCode(): string | undefined {
    const params = new URLSearchParams(window.location.search);
    const fromQuery = params.get("educationCode") || params.get("code");

    if (fromQuery) {
        return fromQuery;
    }

    const studentMatch = window.location.pathname.match(/\/education\/student\/([^/]+)/);
    const teacherMatch = window.location.pathname.match(/\/education\/teacher\/([^/]+)/);

    return studentMatch?.[1] || teacherMatch?.[1] || undefined;
}

function inferProfile(explicitProfile?: string): string {
    if (explicitProfile && explicitProfile.trim()) {
        return explicitProfile.trim();
    }

    if (window.location.pathname.includes("/education/student")) {
        return "education_student";
    }

    if (window.location.pathname.includes("/education/teacher")) {
        return "education_teacher_view_student";
    }

    return "personal";
}

function normalizeCommandAction(action: string): string {
    if (action === "KEY_DOWN") {
        return "KEY_PRESS";
    }

    if (action === "KEY_UP") {
        return "KEY_RELEASE";
    }

    if (action === "MOUSE_DOWN" || action === "MOUSE_UP") {
        return "MOUSE_CLICK";
    }

    return action;
}

export type RemoteWatchTarget = {
    pcId: number;
    pcName?: string;
    profile?: string;
    educationCode?: string;
    supportCode?: string;
    mode?: string;
};

type WatchStatus = "idle" | "pending" | "accepted" | "denied";

export type WebRtcEnvelope = {
    type: "webrtc_signal_opened" | "webrtc_signal" | "webrtc_signal_denied";
    pcId?: number;
    connectionId?: string;
    signal?: Record<string, unknown>;
    event?: string;
    message?: string;
};

function getWatchKey(target: RemoteWatchTarget): string {
    return [target.pcId, inferProfile(target.profile),
        target.educationCode || inferEducationCode() || "", target.supportCode || ""].join("|");
}

export function useRemoteSocket(watchTarget?: RemoteWatchTarget) {
    const socketRef = useRef<WebSocket | null>(null);
    const watchAuthorizationRef = useRef<ReturnType<typeof createWatchAuthorization> | null>(null);
    const signallingListenersRef = useRef(new Set<(message: WebRtcEnvelope) => void>());
    const reconnectTimerRef = useRef<number | null>(null);
    const disposedRef = useRef(false);
    const watchedKeyRef = useRef<string>("");
    const watchRequestIdRef = useRef(0);
    const acceptedKeyRef = useRef<string>("");
    const watchTargetRef = useRef<RemoteWatchTarget | undefined>(watchTarget);
    watchTargetRef.current = watchTarget;
    const [watchStatus, setWatchStatus] = useState<WatchStatus>("idle");

    const requestWatch = useCallback(async (target: RemoteWatchTarget): Promise<void> => {
        const socket = socketRef.current;

        if (
            !socket ||
            socket.readyState !== WebSocket.OPEN ||
            !Number.isSafeInteger(target.pcId) ||
            target.pcId <= 0
        ) {
            return;
        }

        const key = getWatchKey(target);

        if (watchedKeyRef.current === key) {
            return;
        }

        const requestId = ++watchRequestIdRef.current;

        watchAuthorizationRef.current?.stop();

        acceptedKeyRef.current = "";
        watchedKeyRef.current = key;
        setWatchStatus("pending");

        const isCurrent = () =>
            !disposedRef.current &&
            socketRef.current === socket &&
            watchRequestIdRef.current === requestId &&
            watchedKeyRef.current === key;

        try {
            const token = await getValidAccessToken();

            if (!isCurrent() || socket.readyState !== WebSocket.OPEN) {
                return;
            }

            if (!token || useAuthStore.getState().token !== token) {
                throw new Error("Authorization required");
            }

            watchAuthorizationRef.current?.begin(token);

            socket.send(JSON.stringify({
                type: "watch",
                pcId: target.pcId,
                token,
                pcName: target.pcName || "Remote PC",
                profile: inferProfile(target.profile),
                platform: navigator.platform,
                browser: navigator.userAgent,
                mode: target.mode || "React control",
                educationCode: target.educationCode || inferEducationCode(),
                supportCode: target.supportCode,
                username: getUsername(),
            }));

            console.info("REMOTE_WATCH_SENT", target.pcId, inferProfile(target.profile));
        } catch {
            if (!isCurrent()) {
                return;
            }

            watchedKeyRef.current = "";
            acceptedKeyRef.current = "";

            if (useAuthStore.getState().token) {
                setWatchStatus("idle");
                socket.close();
            } else {
                setWatchStatus("denied");
            }
        }
    }, []);

    const [status, setStatus] = useState<RemoteSocketStatus>("connecting");
    const [lastMessage, setLastMessage] = useState<string | null>(null);

    useEffect(() => {
        disposedRef.current = false;

        function connect() {
            if (disposedRef.current) {
                return;
            }

            const wsUrl = getBackendWebSocketUrl();

            console.log("REMOTE_SOCKET_V5_NO_QUERY_TOKEN:", wsUrl);

            setStatus("connecting");

            const socket = new WebSocket(wsUrl);
            socketRef.current = socket;

            const authorization = createWatchAuthorization(socket);
            watchAuthorizationRef.current = authorization;

            socket.onopen = () => {
                if (disposedRef.current || socketRef.current !== socket) {
                    return;
                }
                watchedKeyRef.current = "";
                acceptedKeyRef.current = "";
                setWatchStatus("idle");
                const target = watchTargetRef.current;
                if (target) void requestWatch(target);
                setStatus("connected");
                console.log("REMOTE_SOCKET_CONNECTED");
            };

            socket.onmessage = (event) => {
                if (disposedRef.current || socketRef.current !== socket) {
                    return;
                }
                if (typeof event.data === "string") {
                    setLastMessage(event.data);

                    try {
                        const json = JSON.parse(event.data) as {
                            type?: string;
                            message?: string;
                            action?: string;
                            pcId?: number;
                            authExpiresAt?: number;
                        };

                        if (json.type === "webrtc_signal_opened" ||
                            json.type === "webrtc_signal" ||
                            json.type === "webrtc_signal_denied") {
                            for (const listener of signallingListenersRef.current) {
                                try {
                                    listener(json as WebRtcEnvelope);
                                } catch (error) {
                                    console.error("WebRTC signalling listener failed", error);
                                }
                            }
                        }

                        if (json.type === "watch_accepted") {
                            const target = watchTargetRef.current;
                            if (target && json.pcId === target.pcId && watchedKeyRef.current === getWatchKey(target)) {
                                if (!authorization.accept(json.authExpiresAt)) {
                                    return;
                                }

                                acceptedKeyRef.current = watchedKeyRef.current;
                                setWatchStatus("accepted");
                                console.info("REMOTE_WATCH_ACCEPTED", json.pcId);
                            }
                        } else if (json.type === "watch_auth_renewed") {
                            authorization.renewed(json.authExpiresAt);
                        } else if (json.type === "watch_denied" || json.type === "watch_revoked") {
                            authorization.stop();
                            // A revoked watch must immediately tear down the WebRTC effect.
                            acceptedKeyRef.current = "";
                            setWatchStatus("denied");
                            console.warn(
                                json.type === "watch_revoked" ? "REMOTE_WATCH_REVOKED" : "REMOTE_WATCH_DENIED",
                                json.message || "Access denied",
                            );
                        }

                        if (json.type === "command_denied") {
                            console.warn(
                                "Command denied:",
                                json.message || json.action || event.data,
                            );
                        }
                    } catch {
                        // обычное текстовое сообщение
                    }
                }
            };

            socket.onerror = () => {
                if (disposedRef.current || socketRef.current !== socket) {
                    return;
                }
                setStatus("error");
            };

            socket.onclose = () => {
                authorization.stop();

                if (socketRef.current !== socket) {
                    return;
                }

                watchRequestIdRef.current++;
                watchAuthorizationRef.current = null;
                socketRef.current = null;
                watchedKeyRef.current = "";
                acceptedKeyRef.current = "";
                setWatchStatus("idle");

                if (disposedRef.current) {
                    return;
                }

                setStatus("disconnected");

                if (reconnectTimerRef.current === null) {
                    reconnectTimerRef.current = window.setTimeout(() => {
                        reconnectTimerRef.current = null;
                        connect();
                    }, 1500);
                }
            };
        }

        connect();

        return () => {
            disposedRef.current = true;
            watchRequestIdRef.current++;

            if (reconnectTimerRef.current !== null) {
                window.clearTimeout(reconnectTimerRef.current);
                reconnectTimerRef.current = null;
            }

            try {
                if (socketRef.current?.readyState === WebSocket.OPEN) {
                    socketRef.current.send(JSON.stringify({ type: "stop" }));
                }
            } catch {
                // ignore
            }

            watchAuthorizationRef.current?.stop();
            watchAuthorizationRef.current = null;

            socketRef.current?.close();
            socketRef.current = null;
        };
    }, [requestWatch]);

    const targetPcId = watchTarget?.pcId;
    const targetPcName = watchTarget?.pcName;
    const targetProfile = watchTarget?.profile;
    const targetEducationCode = watchTarget?.educationCode;
    const targetSupportCode = watchTarget?.supportCode;
    const targetMode = watchTarget?.mode;

    useEffect(() => {
        const target = watchTargetRef.current;
        if (!target || !Number.isSafeInteger(target.pcId) || target.pcId <= 0) return;
        void requestWatch(target);
    }, [targetPcId, targetPcName, targetProfile, targetEducationCode, targetSupportCode, targetMode, requestWatch]);

    const sendJson = useCallback((payload: unknown) => {
        const socket = socketRef.current;

        if (!socket || socket.readyState !== WebSocket.OPEN) {
            throw new Error("WebSocket is not connected");
        }

        socket.send(JSON.stringify(payload));
    }, []);

    // The signalling channel must share the *same* authorized /ws/client session.
    const subscribeSignalling = useCallback((listener: (message: WebRtcEnvelope) => void) => {
        signallingListenersRef.current.add(listener);
        return () => {
            signallingListenersRef.current.delete(listener);
        };
    }, []);

    const sendWebRtcMessage = useCallback((payload:
                                               | { type: "webrtc_signal_open"; pcId: number }
                                               | { type: "webrtc_signal_send"; connectionId: string; signal: Record<string, unknown> }
                                               | { type: "webrtc_signal_close"; connectionId: string }) => {
        const target = watchTargetRef.current;
        if (!target ||
            acceptedKeyRef.current !== getWatchKey(target) ||
            socketRef.current?.readyState !== WebSocket.OPEN) {
            throw new Error("Remote watch has not been authorized yet");
        }
        if (payload.type === "webrtc_signal_open" && payload.pcId !== target.pcId) {
            throw new Error("Signalling requested for a different PC");
        }
        sendJson(payload);
    }, [sendJson]);

    const ensureWatch = useCallback((target: RemoteWatchTarget) => {
        if (acceptedKeyRef.current === getWatchKey(target) && socketRef.current?.readyState === WebSocket.OPEN) {
            return;
        }
        // Запрос просмотра идёт прежде команд; до подтверждения backend команды не отправляем.
        void requestWatch(target);
        throw new Error("Remote watch has not been authorized yet");
    }, [requestWatch]);

    const sendCommand = useCallback(
        (payload: SendCommandPayload) => {
            const profile = inferProfile(payload.profile);
            const educationCode = payload.educationCode || inferEducationCode();
            const action = normalizeCommandAction(payload.action);

            ensureWatch({
                pcId: payload.pcId,
                pcName: payload.pcName,
                profile,
                educationCode,
                supportCode: payload.supportCode,
                mode: profile === "education_student" ? "Учебное управление" : "Control",
            });

            sendJson({
                type: "command",
                ...payload,
                action,
                profile,
                educationCode,
                supportCode: payload.supportCode,
            });
        },
        [ensureWatch, sendJson],
    );

    const sendSettings = useCallback(
        (payload: SendSettingsPayload) => {
            const profile = inferProfile(payload.profile);
            const educationCode = payload.educationCode || inferEducationCode();

            ensureWatch({
                pcId: payload.pcId,
                pcName: payload.pcName,
                profile,
                educationCode,
                supportCode: payload.supportCode,
                mode: "Settings",
            });

            sendJson({
                type: "settings",
                ...payload,
                profile,
                educationCode,
                supportCode: payload.supportCode,
            });
        },
        [ensureWatch, sendJson],
    );

    const sendMouseMove = useCallback(
        (payload: SendPointerPayload) => {
            sendCommand({
                pcId: payload.pcId,
                action: "MOUSE_MOVE",
                x: payload.x,
                y: payload.y,
                relativeX: payload.relativeX,
                relativeY: payload.relativeY,
                screenWidth: payload.screenWidth,
                screenHeight: payload.screenHeight,
                profile: payload.profile,
                educationCode: payload.educationCode,
                supportCode: payload.supportCode,
                pcName: payload.pcName,
            });
        },
        [sendCommand],
    );

    const sendMouseDown = useCallback(
        (payload: SendMouseButtonPayload) => {
            sendCommand({
                pcId: payload.pcId,
                action: "MOUSE_CLICK",
                button: payload.button,
                x: payload.x,
                y: payload.y,
                relativeX: payload.relativeX,
                relativeY: payload.relativeY,
                screenWidth: payload.screenWidth,
                screenHeight: payload.screenHeight,
                profile: payload.profile,
                educationCode: payload.educationCode,
                supportCode: payload.supportCode,
                pcName: payload.pcName,
            });
        },
        [sendCommand],
    );

    const sendMouseUp = useCallback(
        (_payload: SendMouseButtonPayload) => {
            // Старый агент работает через MOUSE_CLICK, отдельный MOUSE_UP не нужен.
        },
        [],
    );

    const sendMouseWheel = useCallback(
        (payload: SendWheelPayload) => {
            const delta =
                typeof payload.delta === "number"
                    ? payload.delta
                    : (payload.deltaY || 0) > 0
                        ? 1
                        : -1;

            sendCommand({
                pcId: payload.pcId,
                action: "MOUSE_WHEEL",
                delta,
                x: payload.x,
                y: payload.y,
                relativeX: payload.relativeX,
                relativeY: payload.relativeY,
                screenWidth: payload.screenWidth,
                screenHeight: payload.screenHeight,
                profile: payload.profile,
                educationCode: payload.educationCode,
                supportCode: payload.supportCode,
                pcName: payload.pcName,
            });
        },
        [sendCommand],
    );

    const sendKeyDown = useCallback(
        (payload: SendKeyboardPayload) => {
            sendCommand({
                pcId: payload.pcId,
                action: "KEY_PRESS",
                keyCode:
                    payload.keyCode ||
                    keyToKeyCode(payload.key || "", payload.code || ""),
                key: payload.key,
                code: payload.code,
                ctrl: payload.ctrl ?? payload.ctrlKey ?? false,
                alt: payload.alt ?? payload.altKey ?? false,
                shift: payload.shift ?? payload.shiftKey ?? false,
                metaKey: payload.metaKey ?? false,
                profile: payload.profile,
                educationCode: payload.educationCode,
                supportCode: payload.supportCode,
                pcName: payload.pcName,
            });
        },
        [sendCommand],
    );

    const sendKeyUp = useCallback(
        (payload: SendKeyboardPayload) => {
            sendCommand({
                pcId: payload.pcId,
                action: "KEY_RELEASE",
                keyCode:
                    payload.keyCode ||
                    keyToKeyCode(payload.key || "", payload.code || ""),
                key: payload.key,
                code: payload.code,
                ctrl: payload.ctrl ?? payload.ctrlKey ?? false,
                alt: payload.alt ?? payload.altKey ?? false,
                shift: payload.shift ?? payload.shiftKey ?? false,
                metaKey: payload.metaKey ?? false,
                profile: payload.profile,
                educationCode: payload.educationCode,
                supportCode: payload.supportCode,
                pcName: payload.pcName,
            });
        },
        [sendCommand],
    );


    const sendMetrics = useCallback(
        (payload: SendMetricsPayload) => {
            const fps = typeof payload.fps === "number" && Number.isFinite(payload.fps)
                ? payload.fps
                : null;
            const latency = typeof payload.latency === "number" && Number.isFinite(payload.latency)
                ? payload.latency
                : null;

            if (fps === null && latency === null) {
                return;
            }

            // Метрики не имеют права переключать текущий watch или запрашивать
            // новый профиль доступа. Несколько useRemoteSocket могут слушать
            // одно глобальное событие, поэтому учитываем только свой ПК.
            const target = watchTargetRef.current;
            if (!target || target.pcId !== payload.pcId) {
                return;
            }

            if (socketRef.current?.readyState !== WebSocket.OPEN ||
                acceptedKeyRef.current !== getWatchKey(target)) {
                return;
            }

            sendJson({
                type: "metrics",
                pcId: target.pcId,
                fps: fps ?? 0,
                latency: latency ?? 0,
                mode: payload.mode || target.mode || "Control",
                profile: inferProfile(target.profile),
                educationCode: target.educationCode || inferEducationCode(),
                supportCode: target.supportCode,
            });
        },
        [sendJson],
    );

    useEffect(() => {
        function handleRemoteVideoMetrics(event: Event) {
            const customEvent = event as RemoteVideoMetricsEvent;
            const detail = customEvent.detail;

            if (!detail || !detail.pcId) {
                return;
            }

            try {
                sendMetrics({
                    pcId: detail.pcId,
                    pcName: detail.pcName,
                    fps: detail.fps,
                    latency: detail.latency,
                    mode: "Control",
                });
            } catch {
                // Метрики не критичны: если WS ещё не готов, просто пропускаем измерение.
            }
        }

        window.addEventListener("remote-video-metrics", handleRemoteVideoMetrics);

        return () => {
            window.removeEventListener("remote-video-metrics", handleRemoteVideoMetrics);
        };
    }, [sendMetrics]);
    return {
        status,
        watchStatus,
        lastMessage,
        subscribeSignalling,
        sendWebRtcMessage,
        sendCommand,
        sendSettings,
        sendMouseMove,
        sendMouseDown,
        sendMouseUp,
        sendMouseWheel,
        sendKeyDown,
        sendKeyUp,
        sendMetrics,
    };
}

function keyToKeyCode(key: string, code: string): number {
    if (key.length === 1) {
        return key.toUpperCase().charCodeAt(0);
    }

    const map: Record<string, number> = {
        Enter: 13,
        Escape: 27,
        Esc: 27,
        Backspace: 8,
        Tab: 9,
        Space: 32,
        " ": 32,
        Delete: 46,
        Insert: 45,
        Home: 36,
        End: 35,
        PageUp: 33,
        PageDown: 34,
        ArrowLeft: 37,
        ArrowUp: 38,
        ArrowRight: 39,
        ArrowDown: 40,
        Shift: 16,
        Control: 17,
        Alt: 18,
        Meta: 91,
    };

    if (map[key]) {
        return map[key];
    }

    const functionKey = key.match(/^F(\d{1,2})$/);

    if (functionKey) {
        const n = Number(functionKey[1]);

        if (n >= 1 && n <= 12) {
            return 111 + n;
        }
    }

    const digitCode = code.match(/^Digit(\d)$/);

    if (digitCode) {
        return digitCode[1].charCodeAt(0);
    }

    const keyCode = code.match(/^Key([A-Z])$/);

    if (keyCode) {
        return keyCode[1].charCodeAt(0);
    }

    return 0;
}
