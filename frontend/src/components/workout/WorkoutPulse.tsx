"use client";

import { useEffect, useState } from "react";
import { apiFetch } from "@/lib/api";
import type { WorkoutPlan } from "./Checklist";

type PulseHistory = {
  samples: {
    id: string;
    ts: number;
    bpm: number;
    phase: "work" | "rest";
    template_exercise_id: number | null;
    set_index: number | null;
  }[];
  summary: { count: number; avg: number | null; max: number | null };
};

const clock = new Intl.DateTimeFormat("ru-RU", { timeStyle: "medium" });

export function WorkoutPulse({ plan, token }: { plan: WorkoutPlan; token: string }) {
  // Keep health data out of shared caches and the offline workout queue.
  const [history, setHistory] = useState<PulseHistory | null>(null);
  useEffect(() => {
    let revision = 0;
    async function refresh() {
      const current = ++revision;
      try {
        const result = await apiFetch<PulseHistory>(`/api/workouts/pulse/?date=${plan.date}`, { token });
        if (revision === current) setHistory(result);
      } catch {
        if (revision === current) setHistory(null);
      }
    }
    void refresh();
    window.addEventListener("focus", refresh);
    window.addEventListener("online", refresh);
    return () => {
      revision++;
      window.removeEventListener("focus", refresh);
      window.removeEventListener("online", refresh);
    };
  }, [plan.date, plan.status, token]);

  if (!history?.samples?.length || !history.summary) return null;
  const { samples, summary } = history;
  const names = new Map<number, string>();
  for (const folder of plan.folders) {
    for (const template of folder.templates) {
      for (const exercise of template.exercises) {
        names.set(exercise.template_exercise_id, exercise.source.name);
      }
    }
  }
  const rest = samples.filter(sample => sample.phase === "rest");
  return (
    <section aria-label="Пульс" className="rounded-2xl border border-border bg-surface p-4 text-sm text-text">
      <header className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-base font-semibold">Пульс</h2>
        <span className="text-xs text-text-muted">Только вам</span>
      </header>
      <p className="mt-2">Средний {summary.avg?.toLocaleString("ru-RU", { maximumFractionDigits: 1 })} · максимум {summary.max} уд/мин</p>
      {rest.length > 0 && (
        <p className="mt-1 font-medium">На отдыхе в среднем {Math.round(rest.reduce((sum, s) => sum + s.bpm, 0) / rest.length)} уд/мин</p>
      )}
      <h3 className="mt-4 text-xs text-text-muted">История измерений · {summary.count}</h3>
      <ol aria-label="История измерений" tabIndex={0} className="mt-1 max-h-60 overflow-y-auto divide-y divide-border tabular-nums">
        {samples.map(sample => (
          <li key={sample.id} className="flex items-baseline gap-2 py-2 [content-visibility:auto]">
            <time className="text-xs text-text-muted">{clock.format(sample.ts)}</time>
            <span className="min-w-0 flex-1 break-words">
              {sample.phase === "rest" ? "Отдых" : "Работа"}
              {sample.template_exercise_id !== null && (
                <small className="block text-text-muted">
                  {names.get(sample.template_exercise_id) ?? "Упражнение"} · подход {sample.set_index}
                </small>
              )}
            </span>
            <strong>{sample.bpm} <span className="text-xs font-normal">уд/мин</span></strong>
          </li>
        ))}
      </ol>
    </section>
  );
}
