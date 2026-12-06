import { getAuthErrorMessage } from "../features/auth/authErrors";
import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { AuthCard } from "../shared/ui/AuthCard";
import { Button } from "../shared/ui/Button";
import { TextInput } from "../shared/ui/TextInput";
import { resetPasswordRequest } from "../features/auth/authApi";

export function ResetPasswordPage() {
    const [token, setToken] = useState(() => {
        return new URLSearchParams(window.location.hash.slice(1))
            .get("token") ?? "";
    });

    const [password, setPassword] = useState("");
    const [confirmPassword, setConfirmPassword] = useState("");
    const [loading, setLoading] = useState(false);
    const [completed, setCompleted] = useState(false);
    const [error, setError] = useState("");

    const validToken = token.length >= 32 && token.length <= 512;

    useEffect(() => {
        if (window.location.hash) {
            window.history.replaceState(
                window.history.state,
                "",
                window.location.pathname + window.location.search
            );
        }
    }, []);

    async function handleSubmit(event: React.FormEvent<HTMLFormElement>) {
        event.preventDefault();

        if (loading || !validToken) {
            return;
        }

        setError("");

        if (
            password.length < 12 ||
            password.length > 64 ||
            new TextEncoder().encode(password).length > 72
        ) {
            setError(
                "Пароль должен содержать от 12 до 64 символов и занимать не более 72 байт."
            );
            return;
        }

        if (password !== confirmPassword) {
            setError("Пароли не совпадают");
            return;
        }

        try {
            setLoading(true);

            await resetPasswordRequest({
                token,
                newPassword: password,
                confirmPassword,
            });

            setToken("");
            setPassword("");
            setConfirmPassword("");
            setCompleted(true);
        } catch (requestError) {
            setError(
                getAuthErrorMessage(
                    requestError,
                    "Не удалось изменить пароль."
                )
            );
        } finally {
            setLoading(false);
        }
    }

    return (
        <AuthCard
            icon={completed ? "✅" : "🔐"}
            title={completed ? "Пароль изменён" : "Новый пароль"}
            subtitle={
                completed
                    ? "Восстановление доступа завершено"
                    : "Установите новый пароль для аккаунта RemoDesk"
            }
        >
            {completed ? (
                <div className="rounded-2xl border border-emerald-400/35 bg-emerald-500/10 px-4 py-4 text-sm text-emerald-200">
                    Пароль успешно изменён.
                    Теперь вы можете войти с новым паролем
                    через сайт или Windows-приложение.
                </div>
            ) : validToken ? (
                <form onSubmit={handleSubmit} className="grid gap-4">
                    <TextInput
                        value={password}
                        onChange={(event) => setPassword(event.target.value)}
                        placeholder="Новый пароль"
                        type="password"
                        autoComplete="new-password"
                        required
                        disabled={loading}
                    />

                    <TextInput
                        value={confirmPassword}
                        onChange={(event) => setConfirmPassword(event.target.value)}
                        placeholder="Повторите новый пароль"
                        type="password"
                        autoComplete="new-password"
                        required
                        disabled={loading}
                    />

                    <div className="text-sm leading-relaxed text-white/50">
                        От 12 до 64 символов, включая заглавные
                        и строчные буквы, цифры и специальные символы.
                    </div>

                    <Button type="submit" disabled={loading} className="w-full">
                        {loading ? "Сохранение..." : "Установить новый пароль"}
                    </Button>
                </form>
            ) : (
                <div className="rounded-2xl border border-red-400/35 bg-red-500/10 px-4 py-4 text-sm text-red-200">
                    Ссылка восстановления отсутствует или некорректна.
                    Откройте исходную ссылку из письма RemoDesk
                    либо запросите новое письмо.
                </div>
            )}

            {error && (
                <div className="mt-4 rounded-2xl border border-red-400/35 bg-red-500/10 px-4 py-4 text-sm text-red-200">
                    {error}
                </div>
            )}

            <div className="mt-6 grid gap-3 border-t border-white/10 pt-5 text-center text-sm">
                {!completed && (
                    <Link
                        to="/forgot-password"
                        className="font-bold text-blue-300 hover:text-blue-200"
                    >
                        Запросить новое письмо
                    </Link>
                )}

                <Link
                    to="/login"
                    className="font-bold text-blue-300 hover:text-blue-200"
                >
                    Перейти ко входу
                </Link>
            </div>
        </AuthCard>
    );
}
