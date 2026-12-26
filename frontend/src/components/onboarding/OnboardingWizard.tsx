"use client";

import { Button } from "@/components/ui/Button";
import { Input } from "@/components/ui/Input";
import { useAuth } from "@/state/AuthContext";
import { useRouter } from "next/navigation";
import { useState } from "react";

type Step = {
  title: string;
  fields: {
    name: string;
    label: string;
    type?: string;
    placeholder?: string;
    options?: { value: string; label: string }[];
  }[];
};

const steps: Step[] = [
  {
    title: "Цели и уровень",
    fields: [
      { name: "profile.goal", label: "Цель", placeholder: "strength" },
      { name: "profile.level", label: "Уровень", placeholder: "beginner" },
    ],
  },
  {
    title: "Биометрия",
    fields: [
      { name: "profile.gender", label: "Пол", placeholder: "male" },
      { name: "profile.age", label: "Возраст", type: "number" },
      { name: "profile.weight_kg", label: "Вес (кг)", type: "number" },
      { name: "profile.height_cm", label: "Рост (см)", type: "number" },
    ],
  },
  {
    title: "Оборудование и ограничения",
    fields: [
      {
        name: "profile.equipment",
        label: "Оборудование",
        placeholder: "гантели, штанга",
      },
      {
        name: "profile.health_limitations",
        label: "Ограничения",
        placeholder: "нет",
      },
      {
        name: "profile.preferred_schedule_notes",
        label: "Пожелания к графику",
        placeholder: "понедельник/среда/пятница",
      },
    ],
  },
];

export const OnboardingWizard = () => {
  const router = useRouter();
  const { register, user } = useAuth();
  const [step, setStep] = useState(0);
  const [payload, setPayload] = useState<Record<string, any>>({
    email: "",
    password: "",
    first_name: "",
    profile: {
      goal: "strength",
      level: "beginner",
      gender: "male",
      age: 25,
      weight_kg: 70,
      height_cm: 180,
      equipment: "гантели",
      health_limitations: "",
      preferred_schedule_notes: "",
    },
  });
  const [loading, setLoading] = useState(false);

  const handleChange = (name: string, value: string) => {
    if (name.startsWith("profile.")) {
      const [, key] = name.split(".");
      setPayload((prev) => ({
        ...prev,
        profile: { ...prev.profile, [key]: value },
      }));
    } else {
      setPayload((prev) => ({ ...prev, [name]: value }));
    }
  };

  const submit = async () => {
    try {
      setLoading(true);
      await register(payload);
      // AuthContext switches to quick start after successful registration.
    } catch (error) {
      console.error(error);
    } finally {
      setLoading(false);
    }
  };

  if (user)
    return (
      <section className="mx-auto max-w-xl space-y-3 text-text">
        <div
          className="flex min-h-52 flex-col justify-end rounded-3xl bg-cover bg-center p-6 text-white"
          style={{ backgroundImage: "linear-gradient(transparent,#070a13ed),url(/preset-2.jpg)" }}
        >
          <span className="text-sm">Быстрый старт</span>
          <h1 className="text-3xl font-bold">С чего начнём?</h1>
          <p>Выберите программу и настройте её под себя.</p>
        </div>
        {[
          ["Готовые программы", "Без заполнения с нуля", "/programs?start=presets"],
          ["Составить с AI", "По целям и оборудованию", "/assistant/program"],
          ["Создать самостоятельно", "Свои дни и упражнения", "/programs?start=manual"],
        ].map(([title, hint, path], index) => (
          <button
            key={path}
            className={`flex w-full items-center justify-between rounded-2xl border p-4 text-left ${index ? "border-border bg-surface" : "border-primary bg-primary/10"}`}
            onClick={() => router.push(path)}
          >
            <span>
              <strong>{title}</strong>
              <small className="block text-text-muted">{hint}</small>
            </span>
            ›
          </button>
        ))}
        <Button variant="ghost" onClick={() => router.push("/workout")}>
          Перейти к тренировке
        </Button>
      </section>
    );
  const currentStep = steps[step];

  return (
    <div className="onboarding-panel ui-surface mx-auto max-w-xl rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
      <h2 className="text-2xl font-semibold">Онбординг fitTODOay</h2>
      <p className="mt-1 text-sm text-slate-500">
        Шаг {step + 1} из {steps.length}
      </p>
      <div className="mt-4 space-y-4">
        {step === 0 && (
          <>
            <Input
              label="Email"
              value={payload.email}
              onChange={(e) => handleChange("email", e.target.value)}
              type="email"
              required
            />
            <Input
              label="Пароль"
              value={payload.password}
              onChange={(e) => handleChange("password", e.target.value)}
              type="password"
              required
            />
            <Input
              label="Имя"
              value={payload.first_name}
              onChange={(e) => handleChange("first_name", e.target.value)}
            />
          </>
        )}
        <h3 className="mt-4 font-medium">{currentStep.title}</h3>
        {currentStep.fields.map((field) => (
          <Input
            key={field.name}
            label={field.label}
            value={
              field.name.startsWith("profile.")
                ? payload.profile[field.name.split(".")[1]]
                : payload[field.name]
            }
            onChange={(e) => handleChange(field.name, e.target.value)}
            type={field.type ?? "text"}
            placeholder={field.placeholder}
          />
        ))}
      </div>
      <div className="mt-6 flex justify-between">
        <Button
          variant="ghost"
          disabled={step === 0}
          onClick={() => setStep((prev) => Math.max(prev - 1, 0))}
        >
          Назад
        </Button>
        {step === steps.length - 1 ? (
          <Button onClick={submit} loading={loading}>
            Завершить
          </Button>
        ) : (
          <Button onClick={() => setStep((prev) => prev + 1)}>Далее</Button>
        )}
      </div>
    </div>
  );
};
