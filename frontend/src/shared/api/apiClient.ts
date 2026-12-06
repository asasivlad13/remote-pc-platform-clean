import axios from "axios";
import type { InternalAxiosRequestConfig } from "axios";
import {
    getValidAccessToken,
    refreshAccessToken,
} from "../../features/auth/authSession";

type RetryConfig = InternalAxiosRequestConfig & {
    _retry?: boolean;
};

export const apiClient = axios.create({
    baseURL: "",
    timeout: 15000,
});

function isPublicAuthRequest(url?: string): boolean {
    return /^\/auth\/(?:session\/(?:login|refresh|logout)|login|register|verify-email|resend-verification|forgot-password|reset-password)(?:\?|$)/.test(url || "");
}

apiClient.interceptors.request.use(async (config) => {
    if (isPublicAuthRequest(config.url)) {
        return config;
    }

    const token = await getValidAccessToken();

    if (token) {
        config.headers.Authorization = `Bearer ${token}`;
    }

    return config;
});

apiClient.interceptors.response.use(
    (response) => response,
    async (error: unknown) => {
        if (!axios.isAxiosError(error)) {
            return Promise.reject(error);
        }

        const config = error.config as RetryConfig | undefined;

        if (
            error.response?.status !== 401 ||
            !config ||
            config._retry ||
            isPublicAuthRequest(config.url)
        ) {
            return Promise.reject(error);
        }

        const authorization = config.headers.get("Authorization");

        if (
            typeof authorization !== "string" ||
            !authorization.startsWith("Bearer ")
        ) {
            return Promise.reject(error);
        }

        config._retry = true;

        const token = await refreshAccessToken(
            authorization.substring(7),
        );

        config.headers.Authorization = `Bearer ${token}`;

        return apiClient(config);
    },
);