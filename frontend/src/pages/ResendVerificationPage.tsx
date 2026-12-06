import { getAuthErrorMessage } from "../features/auth/authErrors";
import { useEffect, useState } from "react";
import { Link, useLocation } from "react-router-dom";
import { AuthCard } from "../shared/ui/AuthCard";
import { Button } from "../shared/ui/Button";
import { TextInput } from "../shared/ui/TextInput";
import { resendVerificationRequest } from "../features/auth/authApi";

export function ResendVerificationPage() {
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

        const normalizedEmail = email.trim().toLowerCase();

        if (!normalizedEmail) {
            setError("Введите адрес электронной почты");
            return;
        }

        try {
            setLoading(true);

            await resendVerificationRequest({
                email: normalizedEmail,
            });

            setSuccess(
                "Если аккаунт существует и почта ещё не подтверждена, письмо будет отправлено. Проверьте входящие сообщения и папку «Спам»."
            );

            setCooldown(60);
        } catch (requestError) {
            setError(
                getAuthErrorMessage(
                    requestError,
                    "Не удалось запросить новое письмо."
                )
            );
        } finally {
            setLoading(false);
        }
    }

    return (
        <AuthCard
            icon="✉️"
            title="Повторная отправка письма"
            subtitle="Введите электронную почту своего аккаунта RemoDesk"
        >
            <form onSubmit={handleSubmit} className="grid gap-4">
                <TextInput
                    value={email}
                    onChange={(event) => setEmail(event.target.value)}
                    placeholder="Электронная почта"
                    type="email"
                    autoComplete="email"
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
                            : "Отправить письмо повторно"}
                </Button>

                <div className="text-sm leading-relaxed text-white/50">
                    Повторная отправка доступна не чаще одного раза в минуту.
                </div>
            </form>

            {success && (
                <div className="mt-4 rounded-2xl border border-emerald-400/35 bg-emerald-500/10 px-4 py-4 text-sm text-emerald-200">
                    {success}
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
