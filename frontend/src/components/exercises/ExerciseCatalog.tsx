"use client";

import { useMemo, useState } from "react";
import useSWR from "swr";

import { Button } from "@/components/ui/Button";
import { Modal } from "@/components/ui/Modal";
import { apiFetch, resolveApiUrl } from "@/lib/api";
import { useAuth } from "@/state/AuthContext";

type Facet = { value: string; label: string; count: number };
type Facets = {
  total: number;
  equipment: Facet[];
  difficulty: Facet[];
  category: Facet[];
  muscles: Facet[];
};
type Exercise = {
  id: string;
  name: string;
  english_name?: string | null;
  description?: string | null;
  common_errors?: string | null;
  target_muscles?: string | null;
  primary_muscles?: string[];
  secondary_muscles?: string[];
  equipment?: string | null;
  category?: string | null;
  difficulty?: string | null;
  images?: { order: number; path: string }[];
  has_weight: boolean;
  has_time: boolean;
  default_sets: number | null;
  default_reps: number | null;
  default_weight: number | null;
  default_time: number | null;
  default_rest: number | null;
};
type Folder = { id: number; name: string; is_active: boolean };
type TemplateExercise = { sort_order?: number; exercise?: { id: string } | null };
type Template = {
  id: number;
  folder: number;
  name: string;
  template_exercises?: TemplateExercise[];
};

const PAGE_SIZE = 24;
const imageUrl = (path: string) =>
  resolveApiUrl(`/static/${path.split("/").map(encodeURIComponent).join("/")}`);

const FilterSelect = ({
  label,
  value,
  options,
  onChange,
}: {
  label: string;
  value: string;
  options: Facet[];
  onChange: (value: string) => void;
}) => (
  <label className="space-y-1 text-xs font-semibold text-slate-600 dark:text-slate-300">
    <span>{label}</span>
    <select
      aria-label={label}
      value={value}
      onChange={(event) => onChange(event.target.value)}
      className="form-field h-11 w-full rounded-xl border border-slate-200 bg-white px-3 text-sm text-slate-800 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-100"
    >
      <option value="">Все</option>
      {options.map((option) => (
        <option key={option.value} value={option.value}>
          {option.label} · {option.count}
        </option>
      ))}
    </select>
  </label>
);

export const ExerciseCatalog = () => {
  const { token } = useAuth();
  const [query, setQuery] = useState("");
  const [muscle, setMuscle] = useState("");
  const [equipment, setEquipment] = useState("");
  const [difficulty, setDifficulty] = useState("");
  const [category, setCategory] = useState("");
  const [limit, setLimit] = useState(PAGE_SIZE);
  const [detail, setDetail] = useState<Exercise | null>(null);
  const [adding, setAdding] = useState<Exercise | null>(null);
  const [templateId, setTemplateId] = useState("");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const { data: facets } = useSWR(token ? ["/api/exercises/facets/", token] : null, ([path, auth]) =>
    apiFetch<Facets>(path as string, { token: auth as string }),
  );
  const exercisePath = useMemo(() => {
    const params = new URLSearchParams({ limit: String(limit), offset: "0" });
    if (query.trim()) params.set("q", query.trim());
    if (muscle) params.set("muscles", muscle);
    if (equipment) params.set("equipment", equipment);
    if (difficulty) params.set("difficulty", difficulty);
    if (category) params.set("category", category);
    return `/api/exercises/?${params.toString()}`;
  }, [category, difficulty, equipment, limit, muscle, query]);
  const { data: exercises, isLoading } = useSWR(
    token ? [exercisePath, token] : null,
    ([path, auth]) => apiFetch<Exercise[]>(path as string, { token: auth as string }),
    { keepPreviousData: true, revalidateOnFocus: false },
  );
  const { data: folders } = useSWR(token ? ["/api/programs/folders/", token] : null, ([path, auth]) =>
    apiFetch<Folder[]>(path as string, { token: auth as string }),
  );
  const { data: templates } = useSWR(token ? ["/api/programs/templates/", token] : null, ([path, auth]) =>
    apiFetch<Template[]>(path as string, { token: auth as string }),
  );

  const folderById = useMemo(
    () => new Map((folders ?? []).map((folder) => [folder.id, folder])),
    [folders],
  );
  const selectedTemplate = templates?.find((template) => String(template.id) === templateId);
  const alreadyAdded = Boolean(
    adding && selectedTemplate?.template_exercises?.some((item) => item.exercise?.id === adding.id),
  );
  const filtersActive = Boolean(query || muscle || equipment || difficulty || category);
  const resetFilters = () => {
    setQuery("");
    setMuscle("");
    setEquipment("");
    setDifficulty("");
    setCategory("");
    setLimit(PAGE_SIZE);
  };
  const updateFilter = (setter: (value: string) => void, value: string) => {
    setter(value);
    setLimit(PAGE_SIZE);
  };

  const openAdd = (exercise: Exercise) => {
    setAdding(exercise);
    setTemplateId(templates?.length === 1 ? String(templates[0].id) : "");
    setError(null);
  };
  const addToProgram = async () => {
    if (!token || !adding || !selectedTemplate) {
      setError("Выберите день программы");
      return;
    }
    if (alreadyAdded) {
      setError("Это упражнение уже есть в выбранном дне");
      return;
    }
    setSaving(true);
    setError(null);
    try {
      const nextOrder = Math.max(
        0,
        ...(selectedTemplate.template_exercises ?? []).map((item) => item.sort_order ?? 0),
      ) + 1;
      await apiFetch("/api/programs/template-exercises/", {
        method: "POST",
        token,
        body: JSON.stringify({
          template: selectedTemplate.id,
          exercise_id: adding.id,
          sort_order: nextOrder,
          rep_override: adding.default_reps,
          set_override: adding.default_sets,
          weight_override: adding.has_weight ? adding.default_weight : null,
          time_override: adding.has_time ? adding.default_time : null,
          rest_override: adding.default_rest,
          is_active: true,
        }),
      });
      setNotice(`Упражнение добавлено в «${selectedTemplate.name}»`);
      setAdding(null);
      setTemplateId("");
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : "Не удалось добавить упражнение");
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="space-y-5">
      <section className="rounded-3xl border border-slate-200 bg-gradient-to-br from-white to-primary/5 p-5 shadow-sm dark:border-slate-700 dark:from-slate-900 dark:to-primary/10 sm:p-7">
        <p className="text-xs font-bold uppercase tracking-[0.2em] text-primary">Путеводитель</p>
        <div className="mt-2 flex flex-wrap items-end justify-between gap-3">
          <div>
            <h1 className="text-3xl font-bold text-slate-950 dark:text-white">База упражнений</h1>
            <p className="mt-2 max-w-2xl text-sm text-slate-600 dark:text-slate-300">
              Найдите движение по мышцам, оборудованию и сложности, изучите технику и добавьте его в нужный день программы.
            </p>
          </div>
          <span className="rounded-full bg-primary/10 px-3 py-1 text-sm font-semibold text-primary">
            {facets?.total ?? "—"} упражнений
          </span>
        </div>
      </section>

      <section className="sticky top-16 z-10 rounded-2xl border border-slate-200 bg-white/95 p-3 shadow-sm backdrop-blur dark:border-slate-700 dark:bg-slate-900/95 sm:p-4">
        <label className="block">
          <span className="sr-only">Поиск упражнений</span>
          <input
            aria-label="Поиск упражнений"
            value={query}
            onChange={(event) => updateFilter(setQuery, event.target.value)}
            placeholder="Поиск по названию: жим, тяга, присед…"
            className="form-field h-12 w-full rounded-xl border border-slate-200 bg-slate-50 px-4 text-base dark:border-slate-700 dark:bg-slate-800"
          />
        </label>
        <div className="mt-3 grid grid-cols-2 gap-2 lg:grid-cols-4">
          <FilterSelect label="Мышцы" value={muscle} options={facets?.muscles ?? []} onChange={(v) => updateFilter(setMuscle, v)} />
          <FilterSelect label="Оборудование" value={equipment} options={facets?.equipment ?? []} onChange={(v) => updateFilter(setEquipment, v)} />
          <FilterSelect label="Сложность" value={difficulty} options={facets?.difficulty ?? []} onChange={(v) => updateFilter(setDifficulty, v)} />
          <FilterSelect label="Тип" value={category} options={facets?.category ?? []} onChange={(v) => updateFilter(setCategory, v)} />
        </div>
        {filtersActive && (
          <button type="button" className="mt-3 text-xs font-semibold text-primary" onClick={resetFilters}>
            Сбросить фильтры
          </button>
        )}
      </section>

      {notice && (
        <div role="status" className="rounded-xl border border-emerald-300 bg-emerald-50 px-4 py-3 text-sm text-emerald-800 dark:border-emerald-500/40 dark:bg-emerald-500/10 dark:text-emerald-200">
          {notice}
        </div>
      )}

      {isLoading && !exercises ? (
        <p className="py-10 text-center text-sm text-slate-500">Загружаем упражнения…</p>
      ) : exercises?.length ? (
        <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
          {exercises.map((exercise) => {
            const cover = exercise.images?.[0];
            return (
              <article key={exercise.id} className="overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-sm transition hover:-translate-y-0.5 hover:shadow-md dark:border-slate-700 dark:bg-slate-900">
                {cover ? (
                  // eslint-disable-next-line @next/next/no-img-element
                  <img src={imageUrl(cover.path)} alt="" className="h-44 w-full bg-slate-100 object-contain dark:bg-slate-800" />
                ) : (
                  <div className="flex h-28 items-center justify-center bg-gradient-to-br from-primary/10 to-slate-100 text-4xl text-primary dark:to-slate-800">↗</div>
                )}
                <div className="space-y-3 p-4">
                  <div>
                    <h2 className="text-lg font-bold text-slate-950 dark:text-white">{exercise.name}</h2>
                    {exercise.english_name && <p className="text-xs text-slate-400">{exercise.english_name}</p>}
                  </div>
                  <div className="flex flex-wrap gap-1.5 text-xs">
                    {exercise.primary_muscles?.slice(0, 3).map((item) => <span key={item} className="rounded-full bg-primary/10 px-2 py-1 font-semibold text-primary">{item}</span>)}
                    {exercise.equipment && <span className="rounded-full bg-slate-100 px-2 py-1 text-slate-600 dark:bg-slate-800 dark:text-slate-300">{exercise.equipment}</span>}
                    {exercise.difficulty && <span className="rounded-full bg-slate-100 px-2 py-1 text-slate-600 dark:bg-slate-800 dark:text-slate-300">{exercise.difficulty}</span>}
                  </div>
                  <p className="line-clamp-3 min-h-[3.75rem] text-sm text-slate-600 dark:text-slate-300">
                    {exercise.description || "Описание техники пока не заполнено."}
                  </p>
                  <div className="flex gap-2">
                    <Button type="button" variant="secondary" className="flex-1" onClick={() => setDetail(exercise)}>Подробнее</Button>
                    <Button type="button" className="flex-1" aria-label={`Добавить ${exercise.name} в программу`} onClick={() => openAdd(exercise)}>Добавить</Button>
                  </div>
                </div>
              </article>
            );
          })}
        </div>
      ) : (
        <div className="rounded-2xl border border-dashed border-slate-300 p-8 text-center dark:border-slate-700">
          <p className="font-semibold text-slate-800 dark:text-slate-100">Ничего не найдено</p>
          <button type="button" className="mt-2 text-sm text-primary" onClick={resetFilters}>Сбросить фильтры</button>
        </div>
      )}
      {exercises?.length === limit && limit < (facets?.total ?? Infinity) && (
        <div className="text-center"><Button variant="secondary" onClick={() => setLimit((value) => value + PAGE_SIZE)}>Показать ещё</Button></div>
      )}

      <Modal open={Boolean(detail)} onClose={() => setDetail(null)} title={detail?.name ?? "Упражнение"} className="max-w-3xl" mobileSheet>
        {detail && <div className="space-y-4">
          {detail.images?.[0] && (
            // eslint-disable-next-line @next/next/no-img-element
            <img src={imageUrl(detail.images[0].path)} alt="" className="max-h-80 w-full rounded-xl bg-slate-100 object-contain dark:bg-slate-800" />
          )}
          <div className="flex flex-wrap gap-2 text-xs">
            {[detail.equipment, detail.difficulty, detail.category].filter(Boolean).map((item) => <span key={item!} className="rounded-full bg-slate-100 px-2.5 py-1 dark:bg-slate-800">{item}</span>)}
          </div>
          <div><h3 className="font-semibold">Основные мышцы</h3><p className="text-sm text-slate-600 dark:text-slate-300">{detail.primary_muscles?.join(", ") || detail.target_muscles || "Не указаны"}</p></div>
          {detail.secondary_muscles?.length ? <div><h3 className="font-semibold">Дополнительные мышцы</h3><p className="text-sm text-slate-600 dark:text-slate-300">{detail.secondary_muscles.join(", ")}</p></div> : null}
          <div><h3 className="font-semibold">Техника выполнения</h3><p className="mt-1 whitespace-pre-line text-sm leading-6 text-slate-700 dark:text-slate-200">{detail.description || "Описание пока не заполнено."}</p></div>
          <Button className="w-full" onClick={() => { setDetail(null); openAdd(detail); }}>Добавить в программу</Button>
        </div>}
      </Modal>

      <Modal open={Boolean(adding)} onClose={() => { setAdding(null); setError(null); }} title="Добавить в программу" description={adding?.name} className="max-w-lg" mobileSheet footer={<><Button variant="secondary" onClick={() => setAdding(null)}>Отмена</Button><Button onClick={() => void addToProgram()} disabled={saving || alreadyAdded}>{saving ? "Добавляем…" : "Добавить в день"}</Button></>}>
        <div className="space-y-4">
          <label className="block space-y-1 text-sm font-semibold">
            <span>День программы</span>
            <select aria-label="День программы" value={templateId} onChange={(event) => { setTemplateId(event.target.value); setError(null); }} className="form-field h-12 w-full rounded-xl border border-slate-200 bg-white px-3 dark:border-slate-700 dark:bg-slate-900">
              <option value="">Выберите программу и день</option>
              {(templates ?? []).map((template) => <option key={template.id} value={template.id}>{folderById.get(template.folder)?.name ?? "Программа"} · {template.name}</option>)}
            </select>
          </label>
          {alreadyAdded && <p className="text-sm text-amber-700 dark:text-amber-300">Это упражнение уже есть в выбранном дне.</p>}
          {!templates?.length && <p className="text-sm text-slate-500">Сначала создайте программу и тренировочный день.</p>}
          {error && <p className="rounded-xl bg-red-50 px-3 py-2 text-sm text-red-600 dark:bg-red-500/10 dark:text-red-300">{error}</p>}
        </div>
      </Modal>
    </div>
  );
};
