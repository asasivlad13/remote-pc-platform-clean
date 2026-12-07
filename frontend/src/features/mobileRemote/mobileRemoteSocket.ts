import { createWatchAuthorization, getValidAccessToken } from "../auth/authSession";
import { useAuthStore } from "../auth/authStore";

export type MobileRemoteSocketStatus =
    | "connecting"
    | "connected"
    | "closed"
    | "error";

export type MobileRemoteSocketOptions = {
    pcId: number;
    pcName: string;
    mode: string;
    onStatusChange?: (status: MobileRemoteSocketStatus) => void;
    onMessage?: (message: unknown) => void;
};

function getBackendWebSocketUrl(): string {
    const explicitUrl = import.meta.env.VITE_BACKEND_WS_URL as string | undefined;

    if (explicitUrl && explicitUrl.trim()) {
        return explicitUrl.trim().replace(/\?token=.*$/i, "");
    }

    const protocol = window.location.protocol === "https:" ? "wss:" : "ws:";
    const hostname = window.location.hostname;

    return `${protocol}//${hostname}:8080/ws/client`;
}

export function createMobileRemoteSocket(options: MobileRemoteSocketOptions) {
    const socket = new WebSocket(getBackendWebSocketUrl());
    const authorization = createWatchAuthorization(socket);

    let authorized = false;
    let disposed = false;
    let failed = false;

    function fail() {
        if (disposed || failed) {
            return;
        }

        authorized = false;
        failed = true;
        authorization.stop();

        options.onStatusChange?.("error");
        socket.close();
    }

    socket.onopen = async () => {
        try {
            const token = await getValidAccessToken();

            if (disposed || failed || socket.readyState !== WebSocket.OPEN) {
                return;
            }

            if (!token || useAuthStore.getState().token !== token) {
                fail();
                return;
            }

            authorization.begin(token);

            socket.send(JSON.stringify({
                type: "watch",
                pcId: options.pcId,
                token,
                pcName: options.pcName,
                profile: "personal",
                platform: navigator.platform,
                browser: navigator.userAgent,
                mode: options.mode,
            }));
        } catch {
            fail();
        }
    };

    socket.onclose = () => {
        authorization.stop();
        authorized = false;

        if (!disposed && !failed) {
            options.onStatusChange?.("closed");
        }
    };

    socket.onerror = fail;

    socket.onmessage = (event) => {
        if (disposed || failed) {
            return;
        }

        let message: unknown;

        try {
            message = JSON.parse(event.data);
        } catch {
            message = event.data;
        }

        if (message && typeof message === "object") {
            const response = message as {
                type?: string;
                pcId?: number;
                authExpiresAt?: number;
            };

            if (response.type === "watch_accepted" &&
                response.pcId === options.pcId) {
                if (!authorization.accept(response.authExpiresAt)) {
                    fail();
                    return;
                }

                authorized = true;
                options.onStatusChange?.("connected");
            }

            if (response.type === "watch_auth_renewed") {
                authorization.renewed(response.authExpiresAt);
            }

            if (response.type === "watch_denied" ||
                response.type === "watch_revoked") {
                fail();
            }
        }

        options.onMessage?.(message);
    };

    options.onStatusChange?.("connecting");

    function sendCommand(action: string, data: Record<string, unknown> = {}) {
        if (
            disposed ||
            !authorized ||
            socket.readyState !== WebSocket.OPEN
        ) {
            return false;
        }

        socket.send(JSON.stringify({
            ...data,
            type: "command",
            pcId: options.pcId,
            action,
            profile: "personal",
        }));

        return true;
    }

    function close() {
        if (disposed) {
            return;
        }

        disposed = true;
        authorized = false;
        authorization.stop();

        try {
            if (socket.readyState === WebSocket.OPEN) {
                socket.send(JSON.stringify({ type: "stop" }));
            }
        } finally {
            socket.close();
        }
    }

    return {
        socket,
        sendCommand,
        close,
    };
}
