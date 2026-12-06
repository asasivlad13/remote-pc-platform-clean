import { getAuthErrorMessage } from "../features/auth/authErrors";
import { useEffect, useState } from "react";
import { Link, useLocation } from "react-router-dom";
import { AuthCard } from "../shared/ui/AuthCard";
import { Button } from "../shared/ui/Button";
import { TextInput } from "../shared/ui/TextInput";
import { forgotPasswordRequest } from "../features/auth/authApi";

export function ForgotPasswordPage() {
    const location = useLocation();

    const [email, setEmail] = useState(
        (location.state as { email?: string } | null)?.email ?? ""
    );

    const [loading, setLoading] = useState(false);
    const [error, setError] = useState("");
    const [success, setSuccess] = useState("");
    const [cooldown, setCooldown] = useState(0);

    useEffect(() => {
        if (cooldown <= 0) {
            return;
        }

        const timeout = window.setTimeout(() => {
            setCooldown((value) => Math.max(0, value - 1));
        }, 1000);

        return () => window.clearTimeout(timeout);
    }, [cooldown]);

    async function handleSubmit(event: React.FormEvent<HTMLFormElement>) {
        event.preventDefault();

        if (loading || cooldown > 0) {
            return;
        }

        setError("");
        setSuccess("");

        try {
            setLoading(true);

            await forgotPasswordRequest({
                email: email.trim().toLowerCase(),
            });

            setSuccess(
                "Если аккаунт существует и восстановление доступно, на указанную почту будет отправлено письмо со ссылкой для изменения пароля."
            );

            setCooldown(60);
        } catch (requestError) {
            setError(
                getAuthErrorMessage(
                    requestError,
                    "Не удалось запросить восстановление пароля."
                )
            );
        } finally {
            setLoading(false);
        }
    }

    return (
        <AuthCard
            icon="🔑"
            title="Восстановление пароля"
            subtitle="Введите электронную почту своего аккаунта RemoDesk"
        >
            <form onSubmit={handleSubmit} className="grid gap-4">
                <TextInput
                    value={email}
                    onChange={(event) => setEmail(event.target.value)}
                    placeholder="Электронная почта"
                    type="email"
                    autoComplete="email"
                    required
                    disabled={loading}
                />

                <Button
                    type="submit"
                    disabled={loading || cooldown > 0}
                    className="w-full"
                >
                    {loading
                        ? "Отправка..."
                        : cooldown > 0
                            ? `Повторная отправка через ${cooldown} сек.`
                            : "Восстановить пароль"}
                </Button>
            </form>

            {success && (
                <div className="mt-4 rounded-2xl border border-emerald-400/35 bg-emerald-500/10 px-4 py-4 text-sm text-emerald-200">
                    {success}
                    <div className="mt-2">
                        Ссылка действительна в течение 30 минут.
                        Проверьте также папку «Спам».
                    </div>
                </div>
            )}

            {error && (
                <div className="mt-4 rounded-2xl border border-red-400/35 bg-red-500/10 px-4 py-4 text-sm text-red-200">
                    {error}
                </div>
            )}

            <div className="mt-6 border-t border-white/10 pt-5 text-center text-sm">
                <Link
                    to="/login"
                    className="font-bold text-blue-300 hover:text-blue-200"
                >
                    Вернуться ко входу
                </Link>
            </div>
        </AuthCard>
    );
}
