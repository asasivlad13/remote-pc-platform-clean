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