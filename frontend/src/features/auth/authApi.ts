
import { apiClient } from "../../shared/api/apiClient";
import type {
    AuthMessageResponse,
    AuthRequest,
    AuthTokenResponse,
    RegisterRequest,
    RegisterResponse,
    VerifyEmailRequest,
} from "./authTypes";

type AuthSessionResponse = {
    token: string;
    sessionId: string;
    refreshExpiresAt: string;
};

export async function loginRequest(
    payload: AuthRequest
): Promise<AuthTokenResponse> {
    const response = await apiClient.post<AuthSessionResponse>(
        "/auth/session/login",
        payload,
        { withCredentials: true }
    );

    if (!response.data.token) {
        throw new Error("Session access token is missing");
    }

    return {
        token: response.data.token,
    };
}

export async function registerRequest(
    payload: RegisterRequest
): Promise<RegisterResponse> {
    const response = await apiClient.post<RegisterResponse>(
        "/auth/register",
        payload
    );

    return response.data;
}

export async function verifyEmailRequest(
    payload: VerifyEmailRequest
): Promise<AuthMessageResponse> {
    const response = await apiClient.post<AuthMessageResponse>(
        "/auth/verify-email",
        payload
    );

    return response.data;
}
