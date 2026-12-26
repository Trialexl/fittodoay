"use client";
import { inviteId } from "@/components/social/inviteId";

import { FormEvent, useEffect, useRef, useState } from "react";
import { useRouter, useSearchParams } from "next/navigation";

import { ApiError } from "@/lib/api";
import { useAuth } from "@/state/AuthContext";
import { Input } from "@/components/ui/Input";
import { Button } from "@/components/ui/Button";
import { BrandMark } from "@/components/common/BrandMark";
import { buildDefaultProfile } from "@/lib/profileDefaults";

type Props = {
  greetingFontClassName: string;
};

export const HomePageClient = ({ greetingFontClassName }: Props) => {
  const router = useRouter();
  const searchParams = useSearchParams();
  const { login, register, user, loading } = useAuth();
  const [form, setForm] = useState({ email: "", password: "" });
  const [error, setError] = useState<string | null>(null);
  const [statusText, setStatusText] = useState("Введите email и пароль");
  const [submitting, setSubmitting] = useState(false);
  const bootstrapStarted = useRef(false);
  const registering = useRef(false);
  const invited=inviteId(searchParams);
  const destination=invited?`/social?invite=${invited}`:"/workout";
  const requestedReturnTo = searchParams.get("return_to");
  const safeReturnTo =
    requestedReturnTo?.startsWith("/oauth/consent/?request=") &&
    !requestedReturnTo.includes("\\") &&
    !requestedReturnTo.includes("%")
      ? requestedReturnTo
      : null;

  const finishAuthentication = async () => {
    const localToken =
      typeof window !== "undefined" ? localStorage.getItem("token") : null;
    if (safeReturnTo && localToken) {
      const response = await fetch("/api/auth/session-bootstrap/", {
        method: "POST",
        credentials: "include",
        headers: { Authorization: `Token ${localToken}` },
      });
      if (!response.ok) {
        throw new Error("Session bootstrap failed");
      }
      window.location.assign(safeReturnTo);
      return;
    }
    router.push(registering.current && !invited ? "/onboarding" : destination);
  };

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (!form.email || !form.password) return;

    setSubmitting(true);
    setError(null);
    setStatusText("Входим...");

    try {
      await login(form.email, form.password);
      await finishAuthentication();
      return;
    } catch (err) {
      if (err instanceof ApiError && (err.status === 400 || err.status === 404)) {
        try {
          setStatusText("Создаём аккаунт...");
          registering.current = true;
          await register({
            email: form.email,
            password: form.password,
            profile: buildDefaultProfile(),
          });
          await finishAuthentication();
          return;
        } catch (registerError: unknown) {
          registering.current = false;
          const message =
            registerError instanceof Error ? registerError.message : "Не удалось создать";
          setError(message);
          setStatusText("Введите email и пароль");
        }
        return;
      }

      const message = err instanceof Error ? err.message : "Не удалось войти";
      setError(message);
      setStatusText("Введите email и пароль");
    } finally {
      setSubmitting(false);
    }
  };

  useEffect(() => {
    if (!loading && user && !safeReturnTo && !registering.current) {
      router.replace(destination);
    }
  }, [loading, user, router, safeReturnTo,destination]);

  useEffect(() => {
    if (loading || !user || !safeReturnTo || bootstrapStarted.current) return;
    bootstrapStarted.current = true;
    void finishAuthentication().catch(() => {
      bootstrapStarted.current = false;
      setError("Не удалось восстановить браузерную сессию");
    });
  });

  return (
    <main className="auth-screen flex min-h-[calc(100vh-80px)] flex-col items-center justify-center px-4">
      <section className="auth-intro w-full max-w-4xl text-center">
        <p className="auth-editorial">fitTODOay / ВАШ ЛИЧНЫЙ РИТМ</p>
        <p
          className={`${greetingFontClassName} auth-greeting fade-once text-primary text-[clamp(6rem,27vw,13.5rem)] leading-none tracking-[0.03em]`}
          style={{ width: "70vw", maxWidth: "100%", margin: "0 auto" }}
        >
          Привет
        </p>
        <p className="auth-description">Меньше отвлечений. Больше движения. Ваши программы, подходы и прогресс — в одном пространстве.</p>
      </section>
      <section className="auth-card mt-8 w-full max-w-md rounded-[32px] border border-slate-200 bg-white/90 p-8 text-center shadow-xl backdrop-blur">
        <BrandMark className="mx-auto text-xs tracking-[0.3em] text-slate-400" />
        <p className="mt-2 text-sm text-slate-500">
          Всё, что нужно для тренировки: чеклист дня, таймер отдыха и чистый интерфейс.
          Всё, что тебе так не хватало.
        </p>
        <form className="mt-8 space-y-4 text-left" onSubmit={submit}>
          <Input
            label="Email"
            type="email"
            placeholder="you@example.com"
            value={form.email}
            onChange={(e) => setForm((prev) => ({ ...prev, email: e.target.value }))}
            required
          />
          <Input
            label="Пароль"
            type="password"
            placeholder="••••••••"
            value={form.password}
            onChange={(e) => setForm((prev) => ({ ...prev, password: e.target.value }))}
            required
          />
          {error && <p className="text-sm text-red-500">{error}</p>}
          <Button type="submit" className="w-full" loading={submitting}>
            Начать тренировку
          </Button>
        </form>
        <p className="mt-4 text-xs text-slate-400">{statusText}</p>
      </section>
    </main>
  );
};