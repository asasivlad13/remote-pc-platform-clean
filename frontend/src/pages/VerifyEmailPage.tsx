import { getAuthErrorMessage } from "../features/auth/authErrors";
import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { AuthCard } from "../shared/ui/AuthCard";
import { Button } from "../shared/ui/Button";
import { TextInput } from "../shared/ui/TextInput";
import { verifyEmailRequest } from "../features/auth/authApi";

export function VerifyEmailPage() {
    const [token, setToken] = useState(() => {
        return new URLSearchParams(window.location.hash.slice(1))
            .get("token") ?? "";
    });

    const [password, setPassword] = useState("");
    const [loading, setLoading] = useState(false);
    const [verified, setVerified] = useState(false);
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

    async function handleVerify(event: React.FormEvent<HTMLFormElement>) {
        event.preventDefault();

        if (loading || !validToken) return;

        setError("");
        setLoading(true);

        try {
            await verifyEmailRequest({ token, password });
            setVerified(true);
            setToken("");
            setPassword("");
        } catch (requestError) {
            setError(
                getAuthErrorMessage(
                    requestError,
                    "Не удалось подтвердить электронную почту."
                )
            );
        } finally {
            setLoading(false);
        }
    }

    return (
        <AuthCard
            icon={verified ? "✅" : "✉️"}
            title={verified ? "Почта подтверждена" : "Подтверждение почты"}
            subtitle={
                verified
                    ? "Ваш аккаунт активирован"
                    : "Подтвердите адрес электронной почты RemoDesk"
            }
        >
            <div className="grid gap-4">
                {verified ? (
                    <div className="rounded-2xl border border-emerald-400/35 bg-emerald-500/10 px-4 py-4 text-sm text-emerald-200">
                        Электронная почта успешно подтверждена.
                        Теперь вы можете войти в RemoDesk через сайт
                        или Windows-приложение.
                    </div>
                ) : validToken ? (
                    <form onSubmit={handleVerify} className="grid gap-4">
                        <div className="text-sm leading-relaxed text-white/60">
                            Введите пароль, который вы указали при регистрации,
                            чтобы подтвердить электронную почту и активировать аккаунт.
                        </div>

                        <TextInput
                            type="password"
                            value={password}
                            onChange={(event) => setPassword(event.target.value)}
                            placeholder="Пароль аккаунта"
                            aria-label="Пароль аккаунта"
                            autoComplete="current-password"
                            minLength={12}
                            maxLength={64}
                            disabled={loading}
                            required
                        />

                        <Button
                            type="submit"
                            disabled={loading || !password}
                            className="w-full"
                        >
                            {loading ? "Подтверждение..." : "Подтвердить электронную почту"}
                        </Button>

                        <Link
                            to="/forgot-password"
                            className="text-center text-sm font-bold text-blue-300 hover:text-blue-200"
                        >
                            Забыли пароль?
                        </Link>
                    </form>
                ) : (
                    <div className="rounded-2xl border border-red-400/35 bg-red-500/10 px-4 py-4 text-sm text-red-200">
                        Ссылка подтверждения отсутствует или некорректна.
                        Откройте исходную ссылку из письма RemoDesk.
                    </div>
                )}

                {error && (
                    <div className="rounded-2xl border border-red-400/35 bg-red-500/10 px-4 py-4 text-sm text-red-200">
                        {error}
                    </div>
                )}

                {!verified && (
                    <Link
                        to="/resend-verification"
                        className="text-center font-bold text-blue-300 hover:text-blue-200"
                    >
                        Запросить новое письмо
                    </Link>
                )}

                <Link
                    to="/login"
                    className="text-center font-bold text-blue-300 hover:text-blue-200"
                >
                    Перейти ко входу
                </Link>
            </div>
        </AuthCard>
    );
}
