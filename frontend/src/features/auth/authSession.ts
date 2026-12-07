import axios from "axios";
import { useAuthStore } from "./authStore";

type TokenClaims = {
    exp?: number;
    sid?: string;
};

let refreshInFlight: Promise<string> | null = null;
let refreshingToken: string | null = null;
let logoutInFlight: Promise<void> | null = null;

function readClaims(token: string): TokenClaims {
    try {
        const payload = token.split(".")[1]
            .replace(/-/g, "+")
            .replace(/_/g, "/");

        return JSON.parse(atob(payload)) as TokenClaims;
    } catch {
        return {};
    }
}

export function refreshAccessToken(
    rejectedToken?: string,
): Promise<string> {
    if (logoutInFlight) {
        return Promise.reject(new Error("Logout in progress"));
    }

    const { token, username } = useAuthStore.getState();

    if (!token || !username) {
        return Promise.reject(new Error("Authorization required"));
    }

    if (rejectedToken && rejectedToken !== token) {
        const previousSession = readClaims(rejectedToken).sid;
        const currentSession = readClaims(token).sid;

        if (previousSession && previousSession === currentSession) {
            return Promise.resolve(token);
        }

        return Promise.reject(new Error("Authorization session changed"));
    }

    if (refreshInFlight) {
        if (refreshingToken === token) {
            return refreshInFlight;
        }

        return Promise.reject(new Error("Authorization session changed"));
    }

    refreshingToken = token;

    refreshInFlight = axios.post<{ token: string }>(
        "/auth/session/refresh",
        undefined,
        {
            withCredentials: true,
            headers: { "X-RemoDesk-CSRF": "1" },
            timeout: 15000,
        },
    ).then((response) => {
        const nextToken = response.data.token;
        const current = useAuthStore.getState();

        if (!nextToken) {
            throw new Error("Access token is missing");
        }

        if (current.token !== token || current.username !== username) {
            throw new Error("Authorization session changed");
        }

        current.setAuth(nextToken, username);

        return nextToken;
    }).catch((error: unknown) => {
        if (
            axios.isAxiosError(error) &&
            error.response?.status === 401 &&
            useAuthStore.getState().token === token
        ) {
            useAuthStore.getState().logout();
        }

        throw error;
    }).finally(() => {
        refreshInFlight = null;
        refreshingToken = null;
    });

    return refreshInFlight;
}

export async function getValidAccessToken(): Promise<string | null> {
    if (logoutInFlight) {
        throw new Error("Logout in progress");
    }
    const token = useAuthStore.getState().token;

    if (!token) {
        return null;
    }

    const expiration = readClaims(token).exp;

    if (
        typeof expiration === "number" &&
        expiration * 1000 > Date.now() + 30000
    ) {
        return token;
    }

    return refreshAccessToken();
}

export function logoutSession(): Promise<void> {
    if (logoutInFlight) {
        return logoutInFlight;
    }

    const pendingRefresh = refreshInFlight;

    logoutInFlight = (async () => {
        if (pendingRefresh) {
            await pendingRefresh.catch(() => undefined);
        }

        await axios.post(
            "/auth/session/logout",
            undefined,
            {
                withCredentials: true,
                headers: { "X-RemoDesk-CSRF": "1" },
                timeout: 15000,
            },
        );

        useAuthStore.getState().logout();
    })().finally(() => {
        logoutInFlight = null;
    });

    return logoutInFlight;
}

export function createWatchAuthorization(socket: WebSocket) {
    let timer: number | null = null;
    let generation = 0;
    let lastToken: string | null = null;
    let authSessionId: string | null = null;
    let expiresAt = 0;
    let ackDeadline = 0;
    let lastAttemptAt = 0;
    let inFlight = false;

    function stop() {
        generation++;

        if (timer !== null) {
            window.clearInterval(timer);
            timer = null;
        }

        lastToken = null;
        authSessionId = null;
        expiresAt = 0;
        ackDeadline = 0;
        lastAttemptAt = 0;
        inFlight = false;
    }

    function fail() {
        stop();
        socket.close();
    }

    function begin(token: string) {
        stop();
        lastToken = token;
        authSessionId = readClaims(token).sid ?? null;
    }

    async function tick() {
        if (socket.readyState !== WebSocket.OPEN) {
            stop();
            return;
        }

        const now = Date.now();
        const currentToken = useAuthStore.getState().token;

        if (
            !currentToken ||
            !authSessionId ||
            readClaims(currentToken).sid !== authSessionId ||
            now >= expiresAt ||
            (ackDeadline !== 0 && now >= ackDeadline)
        ) {
            fail();
            return;
        }

        if (
            inFlight ||
            ackDeadline !== 0 ||
            expiresAt - now > 60000 ||
            now - lastAttemptAt < 15000
        ) {
            return;
        }

        const attemptGeneration = generation;

        inFlight = true;
        lastAttemptAt = now;

        try {
            const nextToken = currentToken === lastToken
                ? await refreshAccessToken(currentToken)
                : await getValidAccessToken();

            if (
                generation !== attemptGeneration ||
                socket.readyState !== WebSocket.OPEN
            ) {
                return;
            }

            const storedToken = useAuthStore.getState().token;

            if (
                !nextToken ||
                !storedToken ||
                readClaims(nextToken).sid !== authSessionId ||
                readClaims(storedToken).sid !== authSessionId ||
                Date.now() >= expiresAt
            ) {
                fail();
                return;
            }

            socket.send(JSON.stringify({
                type: "watch_auth_renew",
                token: nextToken,
            }));

            lastToken = nextToken;
            ackDeadline = Date.now() + 15000;
        } catch {
            if (
                generation === attemptGeneration &&
                (!useAuthStore.getState().token ||
                    Date.now() >= expiresAt)
            ) {
                fail();
            }
        } finally {
            if (generation === attemptGeneration) {
                inFlight = false;
            }
        }
    }

    function accept(value: unknown): boolean {
        if (
            !authSessionId ||
            typeof value !== "number" ||
            !Number.isFinite(value) ||
            value <= Date.now()
        ) {
            fail();
            return false;
        }

        expiresAt = value;
        ackDeadline = 0;

        if (timer === null) {
            timer = window.setInterval(() => {
                void tick();
            }, 5000);
        }

        return true;
    }

    function renewed(value: unknown) {
        if (ackDeadline === 0) {
            return;
        }

        accept(value);
    }

    return {
        begin,
        accept,
        renewed,
        stop,
    };
}
