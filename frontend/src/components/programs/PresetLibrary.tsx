"use client";
import { useRef, useState } from "react";
import useSWR from "swr";
import { apiFetch } from "@/lib/api";
import { Button } from "@/components/ui/Button";
import { Modal } from "@/components/ui/Modal";

type Choice = { exercise_id: string; name: string };
type Move = Choice & {
  sets: number;
  reps: number | null;
  seconds: number | null;
  rest: number;
  weight: number | null;
  alternatives: Choice[];
  tip: string;
};
type Day = { name: string; weekday: number; exercises: Move[] };
type Preset = {
  slug: string;
  version: number;
  title: string;
  description: string;
  goal: string;
  level: string;
  place: string;
  equipment: string;
  minutes: number;
  weeks: number;
  days: Day[];
};
function focusStep(node: HTMLElement | null) {
  node?.focus({ preventScroll: true });
  node?.scrollIntoView?.({ block: "start" });
}
function requestId() {
  if (crypto.randomUUID) return crypto.randomUUID();
  // LAN HTTP origins have getRandomValues but not randomUUID.
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 15) | 64;
  bytes[8] = (bytes[8] & 63) | 128;
  const hex = Array.from(bytes, (n) => n.toString(16).padStart(2, "0")).join("");
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join(
    "-",
  );
}
const root = "/api/programs/presets/";
const facets = {
  place: "Место",
  goal: "Цель",
  level: "Уровень",
  days: "Дней в неделю",
  minutes: "До скольких минут",
  equipment: "Оборудование",
};
type Key = keyof typeof facets;
type Filters = Partial<Record<Key, string>>;
const keys = Object.keys(facets) as Key[];
const value = (p: Preset, k: Key) => String(k === "days" ? p.days.length : p[k]);
const card = "rounded-2xl border border-border bg-surface p-4";
const field =
  "mt-1 block w-full min-w-0 rounded-xl border border-border bg-surface-muted p-3 text-base text-text";
function Cover({ item, index, large }: { item: Preset; index: number; large: boolean }) {
  const photo = `url(/preset-${index % 4}.jpg)`;
  return (
    <span
      className={
        large
          ? "flex min-h-44 flex-col justify-end rounded-2xl bg-cover bg-center p-5 text-white"
          : "flex items-center gap-3 rounded-2xl border border-border bg-surface p-3"
      }
      style={large ? { backgroundImage: `linear-gradient(transparent,#070a13ed),${photo}` } : {}}
    >
      {!large && (
        <span
          className="h-20 w-20 shrink-0 rounded-xl bg-cover bg-center"
          style={{ backgroundImage: photo }}
        />
      )}
      <span className="flex-1">
        <span className="text-xs font-semibold uppercase tracking-wide">
          {item.level} · {item.place}
        </span>
        <strong className={large ? "block text-2xl" : "block text-lg"}>{item.title}</strong>
        <span className="text-sm">
          {item.days.length} дн. в неделю · {item.minutes} мин · {item.weeks} нед.
        </span>
      </span>
      {!large && "›"}
    </span>
  );
}
type LibraryProps = {
  token: string;
  close: () => void;
  folders?: { id: number; name: string; is_active: boolean }[];
  onCopy: (id: number) => void;
};
export function PresetLibrary(props: LibraryProps) {
  const { token, close } = props;
  const { data, error, mutate } = useSWR(
    [root, token],
    () => apiFetch<{ results: Preset[] }>(root, { token }),
    { revalidateOnFocus: false, shouldRetryOnError: false },
  );
  const items = data?.results ?? [];
  const [filters, set] = useState<Filters>({});
  const [draft, filter] = useState<Filters | null>(null);
  const [selected, select] = useState<Preset | null>(null);
  if (selected)
    return (
      <PresetEditor
        {...props}
        reload={async () => {
          set({});
          try {
            await mutate();
          } finally {
            select(null);
          }
        }}
        item={selected}
        index={items.indexOf(selected)}
        back={() => select(null)}
      />
    );
  const active = keys.filter((k) => filters[k]);
  const results = items.filter((p) =>
    active.every((k) =>
      k === "minutes"
        ? p.minutes <= Number(filters[k])
        : value(p, k) === filters[k] || (k === "level" && p.level === "Любой"),
    ),
  );
  return (
    <section
      tabIndex={-1}
      ref={focusStep}
      className="scroll-mt-24 outline-none mx-auto max-w-xl space-y-3 text-text"
    >
      <Button variant="ghost" onClick={close}>
        ← Мои планы
      </Button>
      <p className="text-sm text-text-muted">
        Библиотека · {results.length} из {items.length}
      </p>
      <div className="flex items-center justify-between">
        <h2 className="text-2xl font-bold">Программы</h2>
        <Button variant="secondary" aria-label="Фильтры" onClick={() => filter(filters)}>
          Фильтры {active.length || ""}
        </Button>
      </div>
      <div className="flex flex-wrap gap-2">
        {["", "Дом", "Зал"].map((place) => (
          <Button
            key={place}
            variant={(filters.place || "") === place ? "primary" : "secondary"}
            onClick={() => set({ ...filters, place })}
          >
            {place || "Все"}
          </Button>
        ))}
        <Button
          variant={filters.minutes === "30" ? "primary" : "secondary"}
          onClick={() => set({ ...filters, minutes: filters.minutes === "30" ? "" : "30" })}
        >
          ≤ 30 мин
        </Button>
      </div>
      {!!active.length && (
        <div className="flex flex-wrap gap-2">
          {active.map((k) => (
            <button
              key={k}
              className="rounded-full bg-surface-muted p-2 text-sm"
              onClick={() => set({ ...filters, [k]: "" })}
            >
              {facets[k]}: {filters[k]} ×
            </button>
          ))}
          <Button variant="ghost" onClick={() => set({})}>
            Сбросить
          </Button>
        </div>
      )}
      {error ? (
        <Button onClick={() => void mutate()}>Не удалось загрузить. Повторить</Button>
      ) : !data ? (
        <p>Загружаем каталог…</p>
      ) : !results.length ? (
        <p>Совпадений нет. Измените фильтры.</p>
      ) : (
        results.map((item, i) => (
          <button key={item.slug} onClick={() => select(item)} className="block w-full text-left">
            <Cover item={item} index={items.indexOf(item)} large={!i} />
          </button>
        ))
      )}
      {draft && (
        <Modal
          open
          title="Подобрать программу"
          onClose={() => filter(null)}
          footer={
            <>
              <Button variant="ghost" onClick={() => filter({})}>
                Сбросить всё
              </Button>
              <Button
                onClick={() => {
                  set(draft);
                  filter(null);
                }}
              >
                Показать программы
              </Button>
            </>
          }
        >
          {keys.map((k) => (
            <label key={k} className="mb-3 block text-sm">
              {facets[k]}
              <select
                className={field}
                value={draft[k] || ""}
                onChange={(e) => filter({ ...draft, [k]: e.target.value })}
              >
                <option value="">Не важно</option>
                {Array.from(
                  new Set([...items.map((p) => value(p, k)), ...(k === "minutes" ? ["30"] : [])]),
                )
                  .sort((a, b) => a.localeCompare(b, "ru", { numeric: true }))
                  .map((v) => (
                    <option key={v}>{v}</option>
                  ))}
              </select>
            </label>
          ))}
        </Modal>
      )}
    </section>
  );
}
const week = ["Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"];
const summary = (m: Move) =>
  `${m.sets} × ${m.reps ?? `${m.seconds} сек`} · ${m.weight === null ? "подбор веса" : `${m.weight} кг`} · ${m.rest} с отдых`;
function MoveEditor({
  original,
  current,
  save,
  close,
  token,
}: {
  token: string;
  original: Move;
  current: Move;
  save: (m: Move) => void;
  close: () => void;
}) {
  const [choice, choose] = useState<Choice>(current);
  const url = `/api/exercises/${encodeURIComponent(choice.exercise_id)}/`;
  const { data: metadata } = useSWR(
    [url, token],
    () => apiFetch<{ has_weight: boolean }>(url, { token }),
    { shouldRetryOnError: false },
  );
  const options = [original, ...original.alternatives];
  const count = current.reps === null ? "seconds" : "reps";
  return (
    <Modal
      open
      title={choice.name}
      onClose={close}
      footer={
        <>
          <Button variant="ghost" onClick={close}>
            Отмена
          </Button>
          <Button form="preset-edit" type="submit">
            Сохранить
          </Button>
        </>
      }
    >
      <form
        id="preset-edit"
        className="space-y-4"
        onSubmit={(event) => {
          event.preventDefault();
          const inputs = new FormData(event.currentTarget);
          save({
            ...current,
            exercise_id: choice.exercise_id,
            name: choice.name,
            sets: Number(inputs.get("sets")),
            [count]: Number(inputs.get(count)),
            rest: Number(inputs.get("rest")),
            weight: !inputs.get("weight") ? null : Number(inputs.get("weight")),
          });
        }}
      >
        {choice.exercise_id === original.exercise_id && <p>{original.tip}</p>}
        {options.length > 1 && (
          <label className="block">
            Заменить упражнение
            <select
              className={field}
              value={choice.exercise_id}
              onChange={(e) => choose(options[e.target.selectedIndex])}
            >
              {options.map((option) => (
                <option key={option.exercise_id} value={option.exercise_id}>
                  {option.name}
                </option>
              ))}
            </select>
          </label>
        )}
        <div className="grid grid-cols-2 gap-3">
          <label>
            Подходы
            <input
              className={field}
              name="sets"
              type="number"
              min="1"
              max="10"
              required
              defaultValue={current.sets}
            />
          </label>
          <label>
            {count === "seconds" ? "Секунды" : "Повторения"}
            <input
              className={field}
              name={count}
              type="number"
              min="1"
              max={count === "seconds" ? 3600 : 100}
              required
              defaultValue={current[count] ?? ""}
            />
          </label>
        </div>
        <label className="block">
          Отдых, сек
          <input
            className={field}
            name="rest"
            type="number"
            min="1"
            max="900"
            required
            defaultValue={current.rest}
          />
        </label>
        {metadata?.has_weight === false ? (
          <p>Свой вес</p>
        ) : (
          <label className="block">
            Вес, кг
            <input
              key={choice.exercise_id}
              className={field}
              name="weight"
              type="number"
              min="0"
              max="9999.99"
              step="0.01"
              placeholder="Подобрать на тренировке"
              defaultValue={choice.exercise_id === current.exercise_id ? current.weight ?? "" : ""}
            />
          </label>
        )}
      </form>
    </Modal>
  );
}
type CopyResult = { folder_id: number; name: string; is_active: boolean; calibration: boolean };
type Action = "inactive" | "replace" | "combine";
type Schedule = {
  is_active: boolean;
  schedule_type: string;
  schedule_config?: { days_of_week?: number[] };
};
function PresetEditor({
  item,
  index,
  back,
  token,
  close,
  folders,
  onCopy,
  reload,
}: LibraryProps & { reload: () => Promise<void>; item: Preset; index: number; back: () => void }) {
  const [stale, expired] = useState(false);
  function failure(e: unknown) {
    expired(!!e && typeof e === "object" && "status" in e && e.status === 409);
    report(e instanceof Error ? e.message : "Ошибка связи. Повторите попытку.");
  }
  const [setup, configure] = useState(false);
  const [slots, schedule] = useState(() => item.days.map((d) => d.weekday));
  const [action, activate] = useState<Action>("inactive");
  const [saved, finish] = useState<CopyResult | null>(null);
  const [busy, wait] = useState(false);
  const [error, report] = useState("");
  const requests = useRef(new Map<string, string>());
  const active = folders?.filter((f) => f.is_active) ?? [];
  const { data: plans, error: scheduleError } = useSWR(
    setup && active.length ? ["preset-schedules", token, active.map((f) => f.id)] : null,
    async () => {
      const lists = await Promise.all(
        active.map((f) => apiFetch<Schedule[]>(`/api/programs/templates/?folder=${f.id}`, { token })),
      );
      return lists.flat().filter((d) => d.is_active);
    },
    { shouldRetryOnError: false },
  );
  const conflict = slots.filter((n) => plans?.some((d) => d.schedule_config?.days_of_week?.includes(n)));
  const valid = slots.length === item.days.length;
  const [base, setBase] = useState(item.days);
  const [mode, setMode] = useState<"base" | "history" | "ai">("base");
  const [proposal, review] = useState<{ mode: "history" | "ai"; days: Day[]; notes: string[] } | null>(
    null,
  );
  const [days, setDays] = useState(item.days);
  const [tab, open] = useState(0);
  const [editing, edit] = useState<number | null>(null);
  const day = days[tab];
  const scheduled = days.map((d, i) => ({ ...d, weekday: slots[i] }));
  async function preview(next: "history" | "ai") {
    wait(true);
    report("");
    try {
      const result = await apiFetch<{ days: Day[]; notes: string[] }>(`${root}${item.slug}/preview/`, {
        token,
        method: "POST",
        body: JSON.stringify({ version: item.version, mode: next, days: scheduled }),
      });
      if (
        result.days.length !== scheduled.length ||
        scheduled.some((d, i) => {
          const proposed = result.days[i];
          return (
            d.weekday !== proposed.weekday ||
            d.name !== proposed.name ||
            d.exercises.length !== proposed.exercises.length ||
            d.exercises.some((m, j) => m.exercise_id !== proposed.exercises[j].exercise_id)
          );
        })
      )
        throw new Error("Состав предложения не совпадает с программой.");
      review({ mode: next, days: result.days, notes: result.notes });
    } catch (e) {
      failure(e);
    } finally {
      wait(false);
    }
  }
  if (stale)
    return (
      <section tabIndex={-1} ref={focusStep} className="scroll-mt-24 outline-none space-y-3">
        <p role="alert">{error}</p>
        <Button
          disabled={busy}
          onClick={() => {
            wait(true);
            void reload().catch(() => wait(false));
          }}
        >
          Обновить каталог
        </Button>
      </section>
    );
  if (proposal) {
    const changes = proposal.days.flatMap((d, i) =>
      d.exercises
        .map((m, j) => {
          const before = summary(scheduled[i].exercises[j]);
          const after = summary(m);
          return before === after ? null : (
            <div className={card} key={`${i}:${j}`}>
              <b>
                {week[d.weekday]} · {d.name} · {m.name}
              </b>
              <p>
                {before} → {after}
              </p>
            </div>
          );
        })
        .filter(Boolean),
    );
    return (
      <section
        tabIndex={-1}
        ref={focusStep}
        className="scroll-mt-24 outline-none mx-auto max-w-xl space-y-3 text-text"
      >
        <h2 className="text-xl font-bold">
          {proposal.mode === "ai" ? "Предложение AI" : "По истории тренировок"}
        </h2>
        {proposal.notes.map((note, i) => (
          <p key={i}>{note}</p>
        ))}
        {changes.length ? changes : <p>Изменений нет</p>}
        <div className="flex flex-wrap gap-2">
          <Button variant="ghost" onClick={() => review(null)}>
            Отмена
          </Button>
          <Button
            onClick={() => {
              setDays(proposal.days);
              setMode(proposal.mode);
              review(null);
            }}
          >
            Принять изменения
          </Button>
        </div>
      </section>
    );
  }
  async function copy() {
    if (busy || !valid || saved) return;
    wait(true);
    report("");
    try {
      const payload = { version: item.version, mode, action, days: scheduled };
      const key = JSON.stringify(payload);
      const request_id = requests.current.get(key) ?? requestId();
      requests.current.set(key, request_id);
      const result = await apiFetch<CopyResult>(`${root}${item.slug}/copy/`, {
        token,
        method: "POST",
        body: JSON.stringify({ ...payload, request_id }),
      });
      finish(result);
      onCopy(result.folder_id);
    } catch (e) {
      failure(e);
    } finally {
      wait(false);
    }
  }
  if (saved)
    return (
      <section
        tabIndex={-1}
        ref={focusStep}
        className="scroll-mt-24 outline-none mx-auto max-w-xl space-y-4 text-text"
        role="status"
      >
        <h2 className="text-2xl font-bold">{saved.name}</h2>
        <p>
          {saved.is_active ? "Программа активна" : "Сохранена без запуска"} ·{" "}
          {slots.map((n) => week[n]).join(" / ")}
        </p>
        <div className={card}>
          <h3 className="font-bold">
            {saved.calibration ? "Первая тренировка · калибровка" : "Первая тренировка"}
          </h3>
          <p>
            После запуска откройте «Сегодня». Записывайте фактический вес, повторы или время каждого
            подхода. После тренировки проверьте рекомендации для следующего занятия.
          </p>
        </div>
        <Button onClick={close}>Посмотреть мои планы</Button>
      </section>
    );
  if (setup)
    return (
      <fieldset
        tabIndex={-1}
        ref={focusStep}
        disabled={busy}
        className="mx-auto min-w-0 max-w-xl space-y-4 text-text"
      >
        <Button
          variant="ghost"
          onClick={() => {
            configure(false);
            report("");
          }}
        >
          ← К программе
        </Button>
        <p className="text-sm text-text-muted">Последний шаг</p>
        <h2 className="text-2xl font-bold">{item.title}</h2>
        <h3 className="font-bold">Дни тренировок</h3>
        <div className="grid grid-cols-7 gap-1">
          {week.map((label, n) => (
            <button
              key={n}
              className="min-h-11 rounded-xl bg-surface-muted text-sm aria-pressed:bg-primary aria-pressed:text-primary-foreground"
              aria-pressed={slots.includes(n)}
              onClick={() =>
                schedule(
                  slots.includes(n) ? slots.filter((x) => x !== n) : [...slots, n].sort((a, b) => a - b),
                )
              }
            >
              {label}
            </button>
          ))}
        </div>
        <p className="text-sm text-text-muted" aria-live="polite">
          {valid
            ? scheduled.map((d) => `${week[d.weekday]} — ${d.name}`).join(" · ")
            : `Выберите дней: ${days.length} · сейчас ${slots.length}`}
        </p>
        <h3 className="font-bold">Стартовая нагрузка</h3>
        <div className="flex flex-wrap gap-2">
          <Button
            aria-pressed={mode === "base"}
            variant={mode === "base" ? "primary" : "secondary"}
            onClick={() => {
              setDays(base);
              setMode("base");
              report("");
            }}
          >
            Базовый
          </Button>
          {(["history", "ai"] as const).map((m) => (
            <Button
              key={m}
              disabled={!valid}
              aria-pressed={mode === m}
              variant={mode === m ? "primary" : "secondary"}
              onClick={() => preview(m)}
            >
              {m === "ai" ? "С AI" : "По истории"}
            </Button>
          ))}
        </div>
        {mode !== "base" ? (
          <p>
            Принято: {mode === "ai" ? "предложение AI" : "по истории тренировок"}. Базовый вариант
            отменит принятые изменения.
          </p>
        ) : (
          <p>
            Базовый вариант: подходы, повторы и отдых уже заполнены. На первой тренировке отметьте
            фактический вес для калибровки.
          </p>
        )}
        <h3 className="font-bold">{active.length ? "Уже есть активный план" : "Запуск программы"}</h3>
        {!!active.length && <p>{active.map((f) => f.name).join(", ")} · История сохранится.</p>}
        {(["inactive", "replace", "combine"] as const).map((value) =>
          value === "replace" && !active.length ? null : (
            <label
              key={value}
              className={`${card} flex cursor-pointer items-center gap-3 ${value === action ? "ring-2 ring-primary" : ""}`}
            >
              <input
                type="radio"
                name="activation"
                checked={action === value}
                onChange={() => activate(value)}
              />
              {value === "inactive"
                ? "Сохранить новую копию неактивной"
                : value === "replace"
                  ? "Приостановить текущие программы и начать новую"
                  : active.length === 1
                    ? "Оставить обе активными"
                    : active.length
                      ? "Оставить все активными"
                      : "Начать программу"}
            </label>
          ),
        )}
        {action === "combine" && !!conflict.length && (
          <p role="alert" className="text-amber-800 dark:text-amber-300">
            Совпадают дни: {conflict.map((n) => week[n]).join(", ")}. В эти дни будет несколько
            тренировок.
          </p>
        )}
        {action === "combine" &&
          (!folders || scheduleError || plans?.some((d) => !d.schedule_config?.days_of_week)) && (
            <p>Проверьте расписание: возможны другие совпадения.</p>
          )}
        {error && <p role="alert">{error}</p>}
        <Button
          className="w-full"
          disabled={!valid || !!(action === "combine" && active.length && !plans && !scheduleError)}
          loading={busy}
          onClick={copy}
        >
          Добавить в мои планы
        </Button>
      </fieldset>
    );
  return (
    <section
      tabIndex={-1}
      ref={focusStep}
      className="scroll-mt-24 outline-none mx-auto max-w-xl space-y-4 text-text"
    >
      <Button variant="ghost" onClick={back}>
        ← Каталог
      </Button>
      <Cover item={item} index={index} large />
      <p>
        {item.goal} · {item.equipment}
      </p>
      <p className="text-sm text-text-muted">{item.description}</p>
      <div className="flex flex-wrap gap-2">
        {days.map((d, i) => (
          <Button
            key={i}
            aria-pressed={tab === i}
            variant={tab === i ? "primary" : "secondary"}
            onClick={() => open(i)}
          >
            {week[valid ? slots[i] : d.weekday]} · {"ABCDEFG"[i]}
          </Button>
        ))}
      </div>
      <div className={card}>
        <h3 className="pb-2 text-lg font-bold">{day.name}</h3>
        {day.exercises.map((m, i) => (
          <button
            key={i}
            className="flex w-full items-center gap-3 border-t border-border py-3 text-left"
            onClick={() => edit(i)}
          >
            <span className="text-sm text-text-muted">{String(i + 1).padStart(2, "0")}</span>
            <span className="flex-1">
              <b>{m.name}</b>
              <small className="block text-text-muted">{summary(m)}</small>
            </span>
            ›
          </button>
        ))}
      </div>
      <Button className="w-full" onClick={() => configure(true)}>
        Настроить программу
      </Button>
      <p className="text-sm text-text-muted">
        Нажмите на упражнение, чтобы изменить значения или выбрать замену. Это параметры шаблона, не
        индивидуальное назначение.
      </p>
      {editing !== null && (
        <MoveEditor
          token={token}
          original={item.days[tab].exercises[editing]}
          current={day.exercises[editing]}
          close={() => edit(null)}
          save={(m) => {
            const update = (list: Day[]) =>
              list.map((d, i) =>
                i === tab ? { ...d, exercises: d.exercises.map((v, j) => (j === editing ? m : v)) } : d,
              );
            setDays(update);
            setBase(update);
            edit(null);
          }}
        />
      )}
    </section>
  );
}
