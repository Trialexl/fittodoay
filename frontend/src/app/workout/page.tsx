"use client";

import useSWR from "swr";
import { Suspense, useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useRouter, useSearchParams } from "next/navigation";
import { Checklist, type WorkoutPlan } from "@/components/workout/Checklist";
import { WorkoutPulse } from "@/components/workout/WorkoutPulse";
import { WorkoutCalendar } from "@/components/workout/WorkoutCalendar";
import { ApiError, apiFetch } from "@/lib/api";
import { useAuth } from "@/state/AuthContext";

const formatISODate = (value: Date) => {
  const year = value.getFullYear();
  const month = String(value.getMonth() + 1).padStart(2, "0");
  const day = String(value.getDate()).padStart(2, "0");
  return `${year}-${month}-${day}`;
};

const normalizeIsoDate = (value: string) => {
  if (/^\d{4}-\d{2}-\d{2}$/.test(value)) return value;
  const parsed = new Date(value);
  if (Number.isNaN(parsed.getTime())) {
    return value;
  }
  return formatISODate(parsed);
};

const humanizePlanError = (error: unknown) => {
  if (error instanceof ApiError) {
    if (error.status === 401 || error.status === 403) {
      return "Не удалось авторизоваться для загрузки чеклиста.";
    }
    if (error.status === 502 || error.status === 503 || error.status === 504) {
      return "Сервер временно недоступен. Попробуйте обновить страницу через несколько секунд.";
    }
  }
  if (error instanceof Error && error.message.trim()) {
    return error.message;
  }
  return "Не удалось загрузить чеклист тренировки.";
};

type PlanResponse = Pick<WorkoutPlan, "id" | "date" | "status" | "finish_reason" | "weigh_in"> & {
  plan_snapshot: Pick<WorkoutPlan, "folders" | "date">;
  set_logs?: WorkoutPlan["logs"];
};

function fromResponse(data: PlanResponse, query: string): WorkoutPlan {
  const date = normalizeIsoDate(data.date ?? data.plan_snapshot.date ?? query);
  return {
    id: data.id, date, status: data.status, finish_reason: data.finish_reason,
    folders: data.plan_snapshot.folders,
    logs: data.set_logs ?? [],
    weigh_in: data.weigh_in ?? { date, weight_kg: null, note: "" },
  };
}

const WorkoutPageContent = () => {
  const requestId = useRef(0);
  const router = useRouter();
  const searchParams = useSearchParams();
  const { token, user, loading } = useAuth();
  const [plan, setPlan] = useState<WorkoutPlan | null>(null);
  const [planError, setPlanError] = useState<string | null>(null);
  const todayIso = useMemo(() => formatISODate(new Date()), []);
  const initialQueryDate = useMemo(() => {
    const paramDate = searchParams?.get("date");
    if (!paramDate) return todayIso;
    const parsed = new Date(paramDate);
    if (Number.isNaN(parsed.getTime())) return todayIso;
    return normalizeIsoDate(paramDate);
  }, [searchParams, todayIso]);
  const [selectedDate, setSelectedDate] = useState(initialQueryDate);
  const [calendarCursor, setCalendarCursor] = useState(initialQueryDate);
  const [isCalendarOpen, setIsCalendarOpen] = useState(false);
  const normalizedSelectedDate = useMemo(() => normalizeIsoDate(selectedDate), [selectedDate]);

  const cursorDateObj = useMemo(() => {
    const [year, month, day] = calendarCursor.split("-").map(Number);
    return new Date(year, month - 1, day);
  }, [calendarCursor]);

  const calendarRangeStartIso = useMemo(() => {
    const startOfMonth = new Date(cursorDateObj.getFullYear(), cursorDateObj.getMonth(), 1);
    const weekOffset = (startOfMonth.getDay() + 6) % 7;
    const gridStart = new Date(startOfMonth);
    gridStart.setDate(startOfMonth.getDate() - weekOffset);
    return formatISODate(gridStart);
  }, [cursorDateObj]);
  const calendarRangeEndIso = useMemo(() => {
    const start = new Date(`${calendarRangeStartIso}T00:00:00`);
    start.setDate(start.getDate() + 41);
    return formatISODate(start);
  }, [calendarRangeStartIso]);

  const { data: dailyLoads, mutate: refreshLoads } = useSWR(
    token ? ["daily-loads", calendarRangeStartIso, calendarRangeEndIso, token] : null,
    ([, start, end, auth]) =>
      apiFetch<{ items: { date: string; load: number }[] }>(
        `/api/analytics/days/?start=${start}&end=${end}`,
        {
          token: auth as string,
        },
      ),
  );
  const fetchPlan = useCallback(
    async (targetDate?: string) => {
      if (!token) return;
      setPlanError(null);
      const query = targetDate ?? todayIso;
      const params = query ? `?date=${query}` : "";
      const id = ++requestId.current;
      try {
        const data = await apiFetch<PlanResponse>(`/api/workouts/plan/${params}`, { token });
        if (id !== requestId.current) return;
        const next = fromResponse(data, query);
        setPlan(next);
        setSelectedDate(next.date);
      } catch (error) {
        if (id !== requestId.current) return;
        setPlan(null);
        setPlanError(humanizePlanError(error));
      }
    },
    [token, todayIso],
  );

  useEffect(() => {
    if (token && !plan) {
      void fetchPlan(selectedDate);
    }
  }, [token, plan, fetchPlan, selectedDate]);

  useEffect(() => {
    if (!loading && !user) {
      router.replace("/");
    }
  }, [loading, user, router]);

  useEffect(() => {
    if (typeof window === "undefined") return;
    const orientationApi = window.screen?.orientation as
      | (ScreenOrientation & { lock?: (orientation: string) => Promise<void> })
      | undefined;
    if (!orientationApi || typeof orientationApi.lock !== "function") return;

    orientationApi.lock("portrait").catch(() => {
      // Browser may require fullscreen or not support orientation lock on this platform.
    });
  }, []);

  const totalSets = useMemo(() => {
    if (!plan) return 0;
    return plan.folders.reduce(
      (folderAcc, folder) =>
        folderAcc +
        folder.templates.reduce(
          (templateAcc, template) =>
            templateAcc + template.exercises.reduce((exerciseAcc, exercise) => exerciseAcc + exercise.sets.length, 0),
          0,
        ),
      0,
    );
  }, [plan]);
  const completedSets = plan?.logs?.length ?? 0;
  const currentDate = normalizedSelectedDate;
  const loadMap = useMemo(() => {
    const map: Record<string, number> = {};
    dailyLoads?.items.forEach((item) => {
      map[item.date] = item.load;
    });
    return map;
  }, [dailyLoads]);

  const dailyLoad = loadMap[currentDate] ?? completedSets;
  const todayMuscles = useMemo(() => {
    if (!plan) return [];
    const counts = new Map<string, number>();
    plan.folders.forEach((folder) => {
      folder.templates.forEach((template) => {
        template.exercises.forEach((exercise) => {
          const muscles =
            exercise.source.target_muscles
              ?.split(/[\/,]/)
              .map((item) => item.trim())
              .filter(Boolean) ?? [];
          muscles.forEach((muscle) => {
            counts.set(muscle, (counts.get(muscle) ?? 0) + 1);
          });
        });
      });
    });
    return Array.from(counts.entries()).sort((a, b) => b[1] - a[1]);
  }, [plan]);

  if (!user) {
    return null;
  }

  if (!plan && planError) {
    return (
      <div className="space-y-6 overflow-x-hidden">
        <section className="rounded-2xl border border-red-200 bg-red-50/80 p-5 text-center dark:border-red-500/30 dark:bg-red-500/10">
          <p className="text-base font-semibold text-red-700 dark:text-red-200">Чеклист не загрузился</p>
          <p className="mt-2 text-sm text-red-600 dark:text-red-200/90">{planError}</p>
          <button
            type="button"
            onClick={() => void fetchPlan(normalizedSelectedDate)}
            className="mt-4 inline-flex rounded-xl bg-primary px-4 py-2 text-sm font-medium text-white transition hover:bg-primary-dark"
          >
            Повторить загрузку
          </button>
        </section>
      </div>
    );
  }

  return (
    <div className="space-y-6 overflow-x-hidden">
      <Checklist
        key={currentDate}
        plan={plan?.date === currentDate ? plan : null}
        onChangeStatus={async (action, reason) => {
          if (!token || !plan || plan.date !== currentDate) return;
          const id = ++requestId.current;
          const data = await apiFetch<PlanResponse>(`/api/workouts/${action}/`, {
            method: "POST", token, body: JSON.stringify({ date: currentDate, reason }),
          });
          if (id !== requestId.current) return;
          setPlan(fromResponse(data, currentDate));
          void refreshLoads();
        }}
        refresh={() => void fetchPlan(normalizedSelectedDate)}
        todayMuscles={todayMuscles}
        headerDate={currentDate}
        dailyLoad={dailyLoad}
        onOpenCalendar={() => setIsCalendarOpen(true)}
      />
      {token && plan?.date === currentDate && (
        <WorkoutPulse key={`${user.id}:${plan.id}:${currentDate}`} plan={plan} token={token} />
      )}
      <WorkoutCalendar
        open={isCalendarOpen}
        onClose={() => setIsCalendarOpen(false)}
        selectedDate={normalizedSelectedDate}
        cursorDate={calendarCursor}
        onCursorChange={(iso) => setCalendarCursor(iso)}
        loads={loadMap}
        onSelectDate={(iso) => {
          setCalendarCursor(iso);
          setSelectedDate(iso);
          setIsCalendarOpen(false);
          void fetchPlan(iso);
        }}
      />
    </div>
  );
};

export default function WorkoutPage() {
  return (
    <Suspense fallback={<div className="py-10 text-center text-slate-500">Загрузка...</div>}>
      <WorkoutPageContent />
    </Suspense>
  );
}
