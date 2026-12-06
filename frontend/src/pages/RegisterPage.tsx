import { getAuthErrorMessage } from "../features/auth/authErrors";
import { useState } from "react";
import { Link } from "react-router-dom";
import { AuthCard } from "../shared/ui/AuthCard";
import { Button } from "../shared/ui/Button";
import { TextInput } from "../shared/ui/TextInput";
import { registerRequest } from "../features/auth/authApi";

export function RegisterPage() {
    const [email, setEmail] = useState("");
    const [displayName, setDisplayName] = useState("");
    const [password, setPassword] = useState("");
    const [confirmPassword, setConfirmPassword] = useState("");

    const [registrationCompleted, setRegistrationCompleted] = useState(false);
    const [error, setError] = useState("");
    const [loading, setLoading] = useState(false);

    async function handleSubmit(event: React.FormEvent<HTMLFormElement>) {
        event.preventDefault();
        setError("");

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

            await registerRequest({
                email: normalizedEmail,
                displayName: normalizedDisplayName,
                password,
                confirmPassword,
            });

            setEmail(normalizedEmail);
            setPassword("");
            setConfirmPassword("");
            setRegistrationCompleted(true);
        } catch (requestError) {
            setError(
                getAuthErrorMessage(
                    requestError,
                    "Не удалось создать аккаунт. Проверьте введённые данные."
                )
            );
        } finally {
            setLoading(false);
        }
    }

    return (
        <AuthCard
            icon={registrationCompleted ? "✉️" : "📝"}
            title={registrationCompleted ? "Проверьте почту" : "Создание аккаунта"}
            subtitle={
                registrationCompleted
                    ? "Подтвердите адрес электронной почты"
                    : "Зарегистрируйтесь для доступа к системе"
            }
        >
            {!registrationCompleted ? (
                <form onSubmit={handleSubmit} className="grid gap-4">
                    <TextInput
                        value={email}
                        onChange={(event) => setEmail(event.target.value)}
                        placeholder="Электронная почта"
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

                    <div className="text-sm text-white/50">
                        Не менее 12 символов, включая заглавные и строчные буквы,
                        цифры и специальные символы.
                    </div>

                    <Button type="submit" disabled={loading} className="w-full">
                        {loading ? "Создание..." : "Зарегистрироваться"}
                    </Button>
                </form>
            ) : (
                <div className="grid gap-4">
                    <div className="rounded-2xl border border-emerald-400/35 bg-emerald-500/10 px-4 py-4 text-sm text-emerald-200">
                        Письмо подтверждения отправлено на адрес:
                        <div className="mt-2 break-all font-bold">
                            {email}
                        </div>
                    </div>

                    <div className="text-sm leading-relaxed text-white/60">
                        Откройте письмо от RemoDesk, перейдите по ссылке
                        и введите пароль аккаунта для подтверждения регистрации.
                    </div>

                    <div className="text-sm leading-relaxed text-white/50">
                        Ссылка действительна в течение 30 минут.
                        Если письмо не пришло, проверьте папку «Спам».
                    </div>

                    <Link
                        to="/resend-verification"
                        state={{ email }}
                        className="text-center font-bold text-blue-300 hover:text-blue-200"
                    >
                        Отправить письмо повторно
                    </Link>

                    <Link
                        to="/login"
                        className="text-center font-bold text-blue-300 hover:text-blue-200"
                    >
                        Перейти ко входу
                    </Link>
                </div>
            )}

            {error && (
                <div className="mt-4 rounded-2xl border border-red-400/35 bg-red-500/10 px-4 py-3 text-sm text-red-200">
                    {error}
                </div>
            )}

            {!registrationCompleted && (
                <div className="mt-6 border-t border-white/10 pt-5 text-sm text-white/55">
                    Уже есть аккаунт?{" "}
                    <Link
                        to="/login"
                        className="font-bold text-blue-300 hover:text-blue-200"
                    >
                        Войти
                    </Link>
                </div>
            )}
        </AuthCard>
    );
}
