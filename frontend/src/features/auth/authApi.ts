
import { apiClient } from "../../shared/api/apiClient";
import type {
    AuthMessageResponse,
    AuthRequest,
    AuthTokenResponse,
    RegisterRequest,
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
        { withCredentials: true, headers: { "X-RemoDesk-CSRF": "1" } }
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
): Promise<AuthMessageResponse> {
    const response = await apiClient.post<AuthMessageResponse>(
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

export async function resendVerificationRequest(
    payload: { email: string }
): Promise<AuthMessageResponse> {
    const response = await apiClient.post<AuthMessageResponse>(
        "/auth/resend-verification",
        payload
    );

    return response.data;
}

export async function forgotPasswordRequest(
    payload: { email: string }
): Promise<AuthMessageResponse> {
    const response = await apiClient.post<AuthMessageResponse>(
        "/auth/forgot-password",
        payload
    );

    return response.data;
}

export async function resetPasswordRequest(
    payload: {
        token: string;
        newPassword: string;
        confirmPassword: string;
    }
): Promise<AuthMessageResponse> {
    const response = await apiClient.post<AuthMessageResponse>(
        "/auth/reset-password",
        payload
    );

    return response.data;
}
