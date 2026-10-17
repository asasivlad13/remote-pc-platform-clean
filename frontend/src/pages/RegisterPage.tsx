import { useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { AuthCard } from "../shared/ui/AuthCard";
import { Button } from "../shared/ui/Button";
import { TextInput } from "../shared/ui/TextInput";
import {
    registerRequest,
    verifyEmailRequest,
} from "../features/auth/authApi";

export function RegisterPage() {
    const navigate = useNavigate();

    const [email, setEmail] = useState("");
    const [displayName, setDisplayName] = useState("");
    const [password, setPassword] = useState("");
    const [confirmPassword, setConfirmPassword] = useState("");

    const [verificationToken, setVerificationToken] = useState("");
    const [registrationCompleted, setRegistrationCompleted] = useState(false);

    const [error, setError] = useState("");
    const [success, setSuccess] = useState("");
    const [loading, setLoading] = useState(false);

    async function handleSubmit(event: React.FormEvent<HTMLFormElement>) {
        event.preventDefault();

        setError("");
        setSuccess("");

        const normalizedEmail = email.trim().toLowerCase();
        const normalizedDisplayName = displayName.trim();

        if (!normalizedEmail || !normalizedDisplayName || !password || !confirmPassword) {
            setError("Заполните все поля");
            return;
        }

        if (password.length < 12) {
            setError("Пароль должен содержать не менее 12 символов");
            return;
        }

        if (password !== confirmPassword) {
            setError("Пароли не совпадают");
            return;
        }

        try {
            setLoading(true);

            const response = await registerRequest({
                email: normalizedEmail,
                displayName: normalizedDisplayName,
                password,
                confirmPassword,
            });

            setVerificationToken(response.verificationToken);
            setRegistrationCompleted(true);

            setSuccess(
                "Аккаунт создан. Теперь подтвердите email."
            );
        } catch {
            setError(
                "Не удалось создать аккаунт. Проверьте данные или попробуйте другой email."
            );
        } finally {
            setLoading(false);
        }
    }

    async function handleVerifyEmail() {
        setError("");
        setSuccess("");

        const token = verificationToken.trim();

        if (!token) {
            setError("Введите токен подтверждения");
            return;
        }

        try {
            setLoading(true);

            await verifyEmailRequest({
                token,
            });

            setSuccess(
                "Email подтверждён. Сейчас откроется страница входа."
            );

            setTimeout(() => {
                navigate("/login");
            }, 1200);
        } catch {
            setError(
                "Не удалось подтвердить email. Проверьте токен."
            );
        } finally {
            setLoading(false);
        }
    }

    return (
        <AuthCard
            icon="📝"
            title="Создание аккаунта"
            subtitle="Зарегистрируйтесь для доступа к системе"
        >
            {!registrationCompleted ? (
                <form onSubmit={handleSubmit} className="grid gap-4">
                    <TextInput
                        value={email}
                        onChange={(event) => setEmail(event.target.value)}
                        placeholder="Email"
                        type="email"
                        autoComplete="email"
                    />

                    <TextInput
                        value={displayName}
                        onChange={(event) => setDisplayName(event.target.value)}
                        placeholder="Отображаемое имя"
                        autoComplete="name"
                    />

                    <TextInput
                        value={password}
                        onChange={(event) => setPassword(event.target.value)}
                        placeholder="Пароль"
                        type="password"
                        autoComplete="new-password"
                    />

                    <TextInput
                        value={confirmPassword}
                        onChange={(event) => setConfirmPassword(event.target.value)}
                        placeholder="Повторите пароль"
                        type="password"
                        autoComplete="new-password"
                    />

                    <Button
                        type="submit"
                        disabled={loading}
                        className="w-full"
                    >
                        {loading ? "Создание..." : "Зарегистрироваться"}
                    </Button>
                </form>
            ) : (
                <div className="grid gap-4">
                    <div className="text-sm text-white/60">
                        Для локального тестирования backend вернул токен подтверждения.
                        Проверьте его и подтвердите аккаунт.
                    </div>

                    <TextInput
                        value={verificationToken}
                        onChange={(event) =>
                            setVerificationToken(event.target.value)
                        }
                        placeholder="Токен подтверждения"
                    />

                    <Button
                        type="button"
                        disabled={loading}
                        className="w-full"
                        onClick={handleVerifyEmail}
                    >
                        {loading ? "Подтверждение..." : "Подтвердить email"}
                    </Button>
                </div>
            )}

            {error && (
                <div className="mt-4 rounded-2xl border border-red-400/35 bg-red-500/10 px-4 py-3 text-sm text-red-200">
                    ❌ {error}
                </div>
            )}

            {success && (
                <div className="mt-4 rounded-2xl border border-emerald-400/35 bg-emerald-500/10 px-4 py-3 text-sm text-emerald-200">
                    ✅ {success}
                </div>
            )}

            <div className="mt-6 border-t border-white/10 pt-5 text-sm text-white/55">
                Уже есть аккаунт?{" "}
                <Link
                    to="/login"
                    className="font-bold text-blue-300 hover:text-blue-200"
                >
                    Войти
                </Link>
            </div>
        </AuthCard>
    );
}