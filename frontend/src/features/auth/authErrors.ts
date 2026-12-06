import { isAxiosError } from "axios";

const messages = new Map<string, string>([
    ["Invalid credentials", "Неверная электронная почта или пароль."],
    ["Email is not verified", "Подтвердите электронную почту перед входом."],
    ["Email already exists", "Аккаунт с такой электронной почтой уже существует."],
    ["Account is blocked", "Ваш аккаунт заблокирован."],
    ["Account is disabled", "Ваш аккаунт отключён."],
    ["Account is not active", "Ваш аккаунт не активирован."],
    ["Account cannot be activated", "Активация аккаунта недоступна."],
    ["Email is required", "Введите электронную почту."],
    ["Invalid email", "Введите корректный адрес электронной почты."],
    ["Display name is required", "Введите отображаемое имя."],
    ["Display name is too long", "Имя должно содержать не более 100 символов."],
    ["Passwords do not match", "Пароли не совпадают."],
    ["Password must contain at least 12 characters", "Пароль должен содержать не менее 12 символов."],
    ["Password is too long", "Пароль должен содержать не более 64 символов."],
    ["Password is too long for the current password encoder", "Пароль слишком длинный. Используйте не более 72 байт в кодировке UTF-8."],
    ["Password must contain lowercase and uppercase letters, a digit and a special character", "Пароль должен содержать заглавные и строчные буквы, цифры и специальные символы."],
    ["Password must not be the same as email", "Пароль не должен совпадать с электронной почтой."],
    ["Password is too common", "Пароль слишком распространён. Придумайте более надёжный пароль."],
    ["Too many attempts. Try again later.", "Слишком много попыток. Попробуйте позже."],
    ["Too many failed attempts. Try again in 15 minutes.", "Слишком много неудачных попыток. Попробуйте войти позже."],
    ["Too many email requests. Try again later.", "Слишком много запросов на отправку писем. Попробуйте позже."],
    ["Email delivery is not configured", "Отправка писем временно недоступна."],
    ["Email delivery failed", "Не удалось отправить письмо. Попробуйте позже."],
    ["Public web URL is not configured correctly", "Почтовый сервис временно недоступен."],
    ["Verification token is required", "Откройте ссылку подтверждения из письма."],
    ["Invalid verification token", "Ссылка подтверждения недействительна."],
    ["Invalid verification password", "Неверный пароль аккаунта. Проверьте пароль, указанный при регистрации."],
    ["Verification token has already been used", "Ссылка подтверждения уже использована."],
    ["Verification token has been revoked", "Эта ссылка больше не действует. Используйте последнее полученное письмо."],
    ["Verification token has expired", "Срок действия ссылки подтверждения истёк. Запросите новое письмо."],
    ["Invalid or expired password reset token", "Ссылка восстановления недействительна или просрочена. Запросите новое письмо."],
]);

type ApiErrorResponse = {
    code?: string;
    message?: string;
};

function validationMessage(message: string): string {
    if (/(^|;\s*)token:/.test(message)) {
        return "Ссылка отсутствует или некорректна. Запросите новое письмо.";
    }

    if (/(^|;\s*)email:/.test(message)) {
        return "Введите корректный адрес электронной почты.";
    }

    if (/(^|;\s*)displayName:/.test(message)) {
        return "Введите отображаемое имя длиной от 1 до 100 символов.";
    }

    if (/(^|;\s*)(password|confirmPassword|newPassword):/.test(message)) {
        return "Проверьте заполнение полей пароля и требования к его длине.";
    }

    return "Проверьте правильность заполнения полей.";
}

export function getAuthErrorMessage(
    error: unknown,
    fallback: string
): string {
    if (!isAxiosError<ApiErrorResponse>(error)) {
        return fallback;
    }

    if (error.code === "ECONNABORTED" || error.code === "ETIMEDOUT") {
        return "Сервер слишком долго отвечает. Попробуйте снова.";
    }

    if (!error.response) {
        return "Не удалось подключиться к серверу RemoDesk. Проверьте соединение.";
    }

    const { status, data } = error.response;

    if (status === 429) {
        return "Слишком много запросов. Попробуйте позже.";
    }

    const message = typeof data?.message === "string"
        ? data.message
        : "";

    const translated = messages.get(message);

    if (translated) {
        return translated;
    }

    if (data?.code === "VALIDATION_ERROR") {
        return validationMessage(message);
    }

    if (status === 401) {
        return "Не удалось выполнить авторизацию.";
    }

    if (status === 403) {
        return "Доступ запрещён.";
    }

    if (status >= 500) {
        return "Сервис RemoDesk временно недоступен. Попробуйте позже.";
    }

    return fallback;
}
