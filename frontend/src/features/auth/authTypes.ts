
export type AuthRequest = {
    username: string;
    password: string;
};

export type RegisterRequest = {
    email: string;
    displayName: string;
    password: string;
    confirmPassword: string;
};

export type VerifyEmailRequest = {
    token: string;
};

export type AuthTokenResponse = {
    token: string;
};

export type AuthMessageResponse = {
    message: string;
};

export type RegisterResponse = {
    message: string;
    verificationToken: string | null;
};
