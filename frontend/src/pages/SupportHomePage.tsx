import { useEffect, useState } from "react";
import type { ReactNode } from "react";
import { useNavigate } from "react-router-dom";
import {
    ArrowLeft,
    ClipboardCopy,
    Headphones,
    LogIn,
    Monitor,
    Plus,
    ShieldCheck,
    UserRound,
} from "lucide-react";
import {
    createSupportSession,
    joinSupportSession,
} from "../features/support/supportApi";
import { DashboardLayout } from "../shared/ui/DashboardLayout";
import { getMyPcs } from "../features/pcs/pcApi";
import type { PcDetailsResponse } from "../features/pcs/pcTypes";

type SupportRole = "operator" | "client" | null;

export function SupportHomePage() {
    const navigate = useNavigate();

    const [searchValue, setSearchValue] = useState("");
    const [role, setRole] = useState<SupportRole>(null);

    const [title, setTitle] = useState("");
    const [joinCode, setJoinCode] = useState("");
    const [clientPcs, setClientPcs] = useState<PcDetailsResponse[]>([]);
    const [clientPcId, setClientPcId] = useState("");
    const [pcsLoading, setPcsLoading] = useState(false);
    const [pcsError, setPcsError] = useState("");
    const [pcsRefresh, setPcsRefresh] = useState(0);
    const [createdCode, setCreatedCode] = useState("");

    const [loadingCreate, setLoadingCreate] = useState(false);
    const [loadingJoin, setLoadingJoin] = useState(false);

    const [error, setError] = useState("");
    const [notice, setNotice] = useState("");

    const selectedClientPc = clientPcs.find(
        (pc) => String(pc.id) === clientPcId,
    );

    useEffect(() => {
        if (role !== "client") {
            setClientPcs([]);
            setClientPcId("");
            setPcsLoading(false);
            setPcsError("");
            return;
        }

        let mounted = true;

        setPcsLoading(true);
        setPcsError("");

        getMyPcs()
            .then((pcs) => {
                if (!mounted) {
                    return;
                }

                const onlinePcs = pcs.filter(
                    (pc) => pc.status === "ONLINE"
                        && Number.isSafeInteger(pc.id)
                        && pc.id > 0,
                );

                setClientPcs(onlinePcs);

                setClientPcId((current) =>
                    onlinePcs.some((pc) => String(pc.id) === current)
                        ? current
                        : "",
                );
            })
            .catch(() => {
                if (mounted) {
                    setClientPcs([]);
                    setClientPcId("");
                    setPcsError("Не удалось загрузить компьютеры");
                }
            })
            .finally(() => {
                if (mounted) {
                    setPcsLoading(false);
                }
            });

        return () => {
            mounted = false;
        };
    }, [role, pcsRefresh]);

    function showNotice(text: string) {
        setNotice(text);

        window.setTimeout(() => {
            setNotice("");
        }, 3000);
    }

    function selectRole(nextRole: SupportRole) {
        setRole(nextRole);
        setError("");
        setNotice("");
    }

    function returnToRoleSelection() {
        setRole(null);
        setError("");
        setNotice("");
        setTitle("");
        setJoinCode("");
        setCreatedCode("");
    }

    async function handleCreateSession() {
        try {
            setError("");
            setLoadingCreate(true);

            const session = await createSupportSession(title.trim());

            setCreatedCode(session.sessionCode);
            showNotice("Сессия технической поддержки создана");
        } catch (e) {
            setError(
                e instanceof Error
                    ? e.message
                    : "Не удалось создать сессию технической поддержки",
            );
        } finally {
            setLoadingCreate(false);
        }
    }

    async function handleJoinSession() {
        if (loadingJoin || pcsLoading) {
            return;
        }

        const normalizedCode = joinCode.trim();

        if (!normalizedCode) {
            setError("Введите код сессии технической поддержки");
            return;
        }

        if (normalizedCode.length !== 6) {
            setError("Код сессии должен состоять из 6 цифр");
            return;
        }

        if (!selectedClientPc) {
            setError("Выберите компьютер для подключения");
            return;
        }

        try {
            setError("");
            setLoadingJoin(true);

            const session = await joinSupportSession(
                normalizedCode,
                selectedClientPc.id,
            );

            navigate(
                `/support/client/${encodeURIComponent(session.sessionCode)}`,
            );
        } catch (e) {
            setError(
                e instanceof Error
                    ? e.message
                    : "Сессия технической поддержки с таким кодом не найдена",
            );
        } finally {
            setLoadingJoin(false);
        }
    }

    function copyCreatedCode() {
        if (!createdCode) {
            return;
        }

        void navigator.clipboard.writeText(createdCode);
        showNotice("Код скопирован");
    }

    return (
        <DashboardLayout
            searchValue={searchValue}
            onSearchChange={setSearchValue}
        >
            <div className="px-5 py-10 lg:px-12">
                <div className="mb-10 flex flex-wrap items-start justify-between gap-6">
                    <div>
                        <div className="mb-4 inline-flex items-center gap-2 rounded-2xl bg-blue-50 px-4 py-2 text-sm font-black text-blue-700">
                            <Headphones size={18} />
                            Technical Support
                        </div>

                        <h1 className="text-5xl font-black tracking-tight text-slate-950 max-sm:text-4xl">
                            Техническая поддержка
                        </h1>

                        <p className="mt-4 max-w-3xl text-lg font-medium leading-8 text-slate-500">
                            Выберите, с какой стороны вы участвуете в сессии
                            технической поддержки.
                        </p>
                    </div>

                    <button
                        type="button"
                        onClick={() => {
                            if (role) {
                                returnToRoleSelection();
                                return;
                            }

                            navigate("/pcs");
                        }}
                        className="inline-flex h-14 items-center justify-center gap-3 rounded-2xl border border-slate-300 bg-white px-6 text-sm font-black text-slate-700 shadow-sm transition hover:bg-slate-50"
                    >
                        <ArrowLeft size={20} />
                        {role ? "Назад к выбору роли" : "Назад"}
                    </button>
                </div>

                {notice && (
                    <div className="mb-6 rounded-3xl border border-blue-200 bg-blue-50 px-5 py-4 font-bold text-blue-700">
                        {notice}
                    </div>
                )}

                {error && (
                    <div className="mb-6 rounded-3xl border border-red-200 bg-red-50 px-5 py-4 font-bold text-red-700">
                        {error}
                    </div>
                )}

                {role === null && (
                    <div className="grid grid-cols-2 gap-6 max-xl:grid-cols-1">
                        <RoleCard
                            icon={<Headphones size={38} />}
                            title="Я оператор"
                            text="Создайте новую сессию и передайте код клиенту. Привязанный ПК и запущенный агент оператору не требуются."
                            buttonText="Войти как оператор"
                            accent="blue"
                            onClick={() => selectRole("operator")}
                        />

                        <RoleCard
                            icon={<UserRound size={38} />}
                            title="Я клиент"
                            text="Введите код, который сообщил оператор. Для клиентской стороны потребуется зарегистрированный ПК с запущенным агентом."
                            buttonText="Войти как клиент"
                            accent="emerald"
                            onClick={() => selectRole("client")}
                        />
                    </div>
                )}

                {role === "operator" && (
                    <section className="mx-auto max-w-3xl rounded-[32px] border border-slate-200 bg-white p-8 shadow-sm">
                        <div className="mb-6 flex h-16 w-16 items-center justify-center rounded-[24px] bg-blue-50 text-blue-700">
                            <Plus size={34} />
                        </div>

                        <h2 className="text-3xl font-black text-slate-950">
                            Создать сессию
                        </h2>

                        <p className="mt-3 text-base font-medium leading-7 text-slate-500">
                            Вы работаете как оператор. Ваш собственный ПК и агент
                            для создания сессии не нужны.
                        </p>

                        <div className="mt-5 rounded-3xl border border-blue-200 bg-blue-50 p-5 text-sm font-bold leading-6 text-blue-800">
                            После создания передайте шестизначный код клиенту.
                            Когда клиент подключится со своего ПК, его компьютер
                            появится в рабочем месте оператора.
                        </div>

                        <label className="mt-7 block text-sm font-black text-slate-700">
                            Название обращения
                        </label>

                        <input
                            value={title}
                            onChange={(event) => setTitle(event.target.value)}
                            placeholder="Например: помощь с настройкой программы"
                            className="mt-3 h-14 w-full rounded-2xl border border-slate-200 bg-white px-4 text-sm font-bold text-slate-900 outline-none transition focus:border-blue-400 focus:ring-4 focus:ring-blue-100"
                        />

                        <button
                            type="button"
                            onClick={handleCreateSession}
                            disabled={loadingCreate}
                            className="mt-5 inline-flex h-14 w-full items-center justify-center gap-3 rounded-2xl bg-blue-600 px-6 text-sm font-black text-white shadow-lg shadow-blue-600/20 transition hover:bg-blue-700 disabled:bg-slate-300"
                        >
                            <Headphones size={20} />
                            {loadingCreate
                                ? "Создание..."
                                : "Создать сессию технической поддержки"}
                        </button>

                        {createdCode && (
                            <div className="mt-7 rounded-[28px] border border-blue-200 bg-blue-50 p-6">
                                <div className="text-sm font-black uppercase tracking-wide text-blue-700">
                                    Передайте клиенту этот код
                                </div>

                                <button
                                    type="button"
                                    onClick={copyCreatedCode}
                                    className="mt-3 inline-flex items-center gap-3 text-5xl font-black tracking-[0.18em] text-slate-950 max-sm:text-4xl"
                                >
                                    {createdCode}
                                    <ClipboardCopy
                                        size={28}
                                        className="text-blue-600"
                                    />
                                </button>

                                <button
                                    type="button"
                                    onClick={() =>
                                        navigate(
                                            `/support/operator/${encodeURIComponent(
                                                createdCode,
                                            )}`,
                                        )
                                    }
                                    className="mt-6 inline-flex h-14 w-full items-center justify-center gap-3 rounded-2xl bg-slate-950 px-6 text-sm font-black text-white shadow-lg shadow-slate-950/15 transition hover:bg-slate-800"
                                >
                                    <Monitor size={20} />
                                    Перейти в рабочее место оператора
                                </button>
                            </div>
                        )}
                    </section>
                )}

                {role === "client" && (
                    <section className="mx-auto max-w-3xl rounded-[32px] border border-slate-200 bg-white p-8 shadow-sm">
                        <div className="mb-6 flex h-16 w-16 items-center justify-center rounded-[24px] bg-emerald-50 text-emerald-700">
                            <LogIn size={34} />
                        </div>

                        <h2 className="text-3xl font-black text-slate-950">
                            Подключиться как клиент
                        </h2>

                        <p className="mt-3 text-base font-medium leading-7 text-slate-500">
                            Введите код сессии, который сообщил оператор.
                        </p>

                        <div className="mt-5 rounded-3xl border border-emerald-200 bg-emerald-50 p-5 text-sm font-bold leading-6 text-emerald-800">
                            На клиентском компьютере должен быть установлен,
                            зарегистрирован и запущен агент RemoDesk.
                        </div>

                        <label className="mt-7 block text-sm font-black text-slate-700">
                            Код сессии
                        </label>

                        <input
                            value={joinCode}
                            onChange={(event) =>
                                setJoinCode(
                                    event.target.value
                                        .replace(/\D/g, "")
                                        .slice(0, 6),
                                )
                            }
                            onKeyDown={(event) => {
                                if (event.key === "Enter") {
                                    void handleJoinSession();
                                }
                            }}
                            placeholder="000000"
                            maxLength={6}
                            className="mt-3 h-16 w-full rounded-2xl border border-slate-200 bg-white px-4 text-center text-3xl font-black tracking-[0.25em] text-slate-950 outline-none transition focus:border-emerald-400 focus:ring-4 focus:ring-emerald-100"
                        />

                        <label
                            htmlFor="support-client-pc"
                            className="mt-7 block text-sm font-black text-slate-700"
                        >
                            Компьютер для технической поддержки
                        </label>

                        <div className="mt-3 flex flex-wrap gap-2">
                            <select
                                id="support-client-pc"
                                value={clientPcId}
                                onChange={(event) => setClientPcId(event.target.value)}
                                disabled={pcsLoading || loadingJoin}
                                className="h-14 min-w-0 flex-1 rounded-2xl border border-slate-200 bg-white px-4 text-sm font-bold text-slate-900 disabled:opacity-50"
                            >
                                <option value="">
                                    {pcsLoading
                                        ? "Загрузка..."
                                        : "Выберите компьютер"}
                                </option>

                                {clientPcs.map((pc) => (
                                    <option key={pc.id} value={String(pc.id)}>
                                        {pc.name}
                                    </option>
                                ))}
                            </select>

                            <button
                                type="button"
                                onClick={() => setPcsRefresh((value) => value + 1)}
                                disabled={pcsLoading || loadingJoin}
                                className="h-14 rounded-2xl border border-slate-300 bg-white px-4 text-sm font-black text-slate-700 disabled:opacity-50"
                            >
                                Обновить
                            </button>
                        </div>

                        {pcsError ? (
                            <p className="mt-3 text-sm font-bold text-red-600">
                                {pcsError}
                            </p>
                        ) : !pcsLoading && clientPcs.length === 0 ? (
                            <p className="mt-3 text-sm font-bold text-slate-500">
                                Нет подключённых компьютеров. Запустите агент RemoDesk и обновите список.
                            </p>
                        ) : null}

                        <p className="mt-3 text-sm text-slate-500">
                            Оператор сможет просматривать экран выбранного компьютера только после вашего разрешения.
                        </p>

                        <button
                            type="button"
                            onClick={handleJoinSession}
                            disabled={loadingJoin || pcsLoading || !selectedClientPc}
                            className="mt-5 inline-flex h-14 w-full items-center justify-center gap-3 rounded-2xl bg-emerald-600 px-6 text-sm font-black text-white shadow-lg shadow-emerald-600/20 transition hover:bg-emerald-700 disabled:bg-slate-300"
                        >
                            <ShieldCheck size={20} />
                            {loadingJoin
                                ? "Подключение..."
                                : "Подключиться к сессии"}
                        </button>
                    </section>
                )}
            </div>
        </DashboardLayout>
    );
}

function RoleCard({
                      icon,
                      title,
                      text,
                      buttonText,
                      accent,
                      onClick,
                  }: {
    icon: ReactNode;
    title: string;
    text: string;
    buttonText: string;
    accent: "blue" | "emerald";
    onClick: () => void;
}) {
    const styles =
        accent === "blue"
            ? {
                icon: "bg-blue-50 text-blue-700",
                button: "bg-blue-600 hover:bg-blue-700 shadow-blue-600/20",
            }
            : {
                icon: "bg-emerald-50 text-emerald-700",
                button:
                    "bg-emerald-600 hover:bg-emerald-700 shadow-emerald-600/20",
            };

    return (
        <article className="rounded-[32px] border border-slate-200 bg-white p-8 shadow-sm transition hover:-translate-y-1 hover:shadow-xl">
            <div
                className={`mb-6 flex h-16 w-16 items-center justify-center rounded-[24px] ${styles.icon}`}
            >
                {icon}
            </div>

            <h2 className="text-3xl font-black text-slate-950">
                {title}
            </h2>

            <p className="mt-3 min-h-[84px] text-base font-medium leading-7 text-slate-500">
                {text}
            </p>

            <button
                type="button"
                onClick={onClick}
                className={`mt-7 inline-flex h-14 w-full items-center justify-center rounded-2xl px-6 text-sm font-black text-white shadow-lg transition ${styles.button}`}
            >
                {buttonText}
            </button>
        </article>
    );
}