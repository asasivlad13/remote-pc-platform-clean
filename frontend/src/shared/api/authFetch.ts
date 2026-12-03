import {
    getValidAccessToken,
    refreshAccessToken,
} from "../../features/auth/authSession";
import { useAuthStore } from "../../features/auth/authStore";

export async function authFetch(
    url: string,
    init: RequestInit = {},
): Promise<Response> {
    const token = await getValidAccessToken();

    if (!token || useAuthStore.getState().token !== token) {
        throw new Error("Authorization required");
    }

    const headers = new Headers(init.headers);
    headers.set("Authorization", `Bearer ${token}`);

    const response = await fetch(url, {
        ...init,
        headers,
    });

    if (response.status !== 401) {
        return response;
    }

    const nextToken = await refreshAccessToken(token);

    if (useAuthStore.getState().token !== nextToken) {
        throw new Error("Authorization session changed");
    }

    headers.set("Authorization", `Bearer ${nextToken}`);

    return fetch(url, {
        ...init,
        headers,
    });
}