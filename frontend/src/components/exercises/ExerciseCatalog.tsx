"use client";
/* eslint-disable @next/next/no-img-element */

import { useEffect, useMemo, useState } from "react";
import useSWR from "swr";

import { ExerciseInfoModal } from "@/components/exercises/ExerciseInfoModal";
import { ExerciseInfoState } from "@/components/exercises/exerciseInfo";
import { SortableExerciseList, SortableExerciseItem } from "@/components/programs/SortableExerciseList";
import { Button } from "@/components/ui/Button";
import { Modal } from "@/components/ui/Modal";
import { apiFetch, resolveApiUrl } from "@/lib/api";
import { useAuth } from "@/state/AuthContext";

type Facet = { value: string; label: string; count: number };
type Facets = { total: number; equipment: Facet[]; difficulty: Facet[]; category: Facet[]; muscles: Facet[] };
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
  source?: "system" | "custom";
  customExerciseId?: number;
  photoUrl?: string | null;
  equipmentValue?: string;
  difficultyValue?: string;
  categoryValue?: string;
};
type CustomExercise = {
  id: number;
  source: "custom";
  name: string;
  description?: string | null;
  target_muscles?: string | null;
  primary_muscles: string[];
  equipment: string;
  difficulty: string;
  category: string;
  photo_url?: string | null;
  has_weight: boolean;
  has_time: boolean;
  default_sets: number | null;
  default_reps: number | null;
  default_weight: number | null;
  default_time: number | null;
  default_rest: number | null;
};
type Folder = { id: number; name: string; is_active: boolean };
type TemplateExercise = {
  id: number;
  sort_order?: number;
  exercise?: { id: string; name?: string } | null;
  custom_exercise?: { id?: number; name?: string } | null;
};
type Template = { id: number; folder: number; name: string; template_exercises?: TemplateExercise[] };
type FilterKey = "muscle" | "equipment" | "difficulty" | "category";

const PAGE_SIZE = 24;
const imageUrl = (path: string) => resolveApiUrl(`/static/${path.split("/").map(encodeURIComponent).join("/")}`);

const InfoIcon = () => (
  <svg viewBox="0 0 20 20" className="h-5 w-5" fill="none" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
    <circle cx="10" cy="10" r="7.25" /><path d="M10 9v5M10 6.2h.01" strokeLinecap="round" />
  </svg>
);
const PlusIcon = () => (
  <svg viewBox="0 0 20 20" className="h-5 w-5" fill="none" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
    <path d="M10 4v12M4 10h12" strokeLinecap="round" />
  </svg>
);
const FilterIcon = () => (
  <svg viewBox="0 0 20 20" className="h-5 w-5" fill="none" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
    <path d="M3 5h14M6 10h8M8 15h4" strokeLinecap="round" />
  </svg>
);
const EditIcon = () => (
  <svg viewBox="0 0 20 20" className="h-5 w-5" fill="none" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
    <path d="M4 15.5V17h1.5L15 7.5 13.5 6 4 15.5Z" strokeLinejoin="round" />
    <path d="m12.8 6.7 2.5 2.5" strokeLinecap="round" />
  </svg>
);
const TrashIcon = () => (
  <svg viewBox="0 0 20 20" className="h-5 w-5" fill="none" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
    <path d="M4 6h12M8.5 6V4.5h3V6M6.5 6l.7 9.5a1 1 0 0 0 1 .95h3.6a1 1 0 0 0 1-.95l.7-9.5" strokeLinecap="round" strokeLinejoin="round" />
    <path d="M9.2 9v5M10.8 9v5" strokeLinecap="round" />
  </svg>
);

const PrivatePhoto = ({ url, token, alt }: { url: string; token: string; alt: string }) => {
  const [src, setSrc] = useState<string | null>(null);
  useEffect(() => {
    let active = true;
    let objectUrl: string | null = null;
    void fetch(resolveApiUrl(url), { headers: { Authorization: `Token ${token}` } })
      .then((response) => response.ok ? response.blob() : Promise.reject(new Error("photo")))
      .then((blob) => {
        objectUrl = URL.createObjectURL(blob);
        if (active) setSrc(objectUrl);
      })
      .catch(() => undefined);
    return () => {
      active = false;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [token, url]);
  if (!src) return <div className="flex h-48 items-center justify-center bg-primary/10 text-4xl text-primary">↗</div>;
  return <img src={src} alt={alt} className="h-48 w-full object-contain" />;
};

const IconButton = ({ label, children, onClick, primary = false }: { label: string; children: React.ReactNode; onClick: () => void; primary?: boolean }) => (
  <button
    type="button"
    title={label}
    aria-label={label}
    onClick={onClick}
    className={`inline-flex h-11 w-11 items-center justify-center rounded-full border transition active:scale-95 ${primary ? "border-primary bg-primary text-white shadow-sm" : "border-slate-200 bg-white text-slate-600 hover:border-primary hover:text-primary dark:border-slate-700 dark:bg-slate-800 dark:text-slate-200"}`}
  >
    {children}
  </button>
);

const ChoiceGroup = ({ label, options, values, onToggle }: { label: string; options: Facet[]; values: string[]; onToggle: (value: string) => void }) => (
  <fieldset className="space-y-2">
    <legend className="text-sm font-bold text-slate-900 dark:text-slate-100">{label}</legend>
    <div className="flex flex-wrap gap-2">
      {options.map((option) => {
        const selected = values.includes(option.value);
        return (
          <button
            key={option.value}
            type="button"
            aria-pressed={selected}
            onClick={() => onToggle(option.value)}
            className={`rounded-full border px-3 py-2 text-sm transition ${selected ? "border-primary bg-primary/15 font-semibold text-primary ring-1 ring-primary" : "border-slate-200 bg-slate-50 text-slate-700 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-200"}`}
          >
            {option.label} <span className="opacity-60">· {option.count}</span>
          </button>
        );
      })}
    </div>
  </fieldset>
);

export const ExerciseCatalog = () => {
  const { token } = useAuth();
  const [query, setQuery] = useState("");
  const [muscles, setMuscles] = useState<string[]>([]);
  const [equipment, setEquipment] = useState<string[]>([]);
  const [difficulty, setDifficulty] = useState<string[]>([]);
  const [category, setCategory] = useState<string[]>([]);
  const [filtersOpen, setFiltersOpen] = useState(false);
  const [limit, setLimit] = useState(PAGE_SIZE);
  const [detail, setDetail] = useState<ExerciseInfoState | null>(null);
  const [adding, setAdding] = useState<Exercise | null>(null);
  const [folderId, setFolderId] = useState("");
  const [templateId, setTemplateId] = useState("");
  const [exerciseOrder, setExerciseOrder] = useState<number[]>([]);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [createOpen, setCreateOpen] = useState(false);
  const [customName, setCustomName] = useState("");
  const [customDescription, setCustomDescription] = useState("");
  const [customMuscles, setCustomMuscles] = useState<string[]>([]);
  const [customEquipment, setCustomEquipment] = useState("");
  const [customDifficulty, setCustomDifficulty] = useState("");
  const [customCategory, setCustomCategory] = useState("");
  const [customPhoto, setCustomPhoto] = useState<File | null>(null);
  const [creating, setCreating] = useState(false);
  const [createError, setCreateError] = useState<string | null>(null);
  const [editingCustom, setEditingCustom] = useState<Exercise | null>(null);
  const [editError, setEditError] = useState<string | null>(null);
  const [savingEdit, setSavingEdit] = useState(false);
  const [deletingCustom, setDeletingCustom] = useState<Exercise | null>(null);
  const [deleteError, setDeleteError] = useState<string | null>(null);
  const [deleting, setDeleting] = useState(false);

  const { data: facets } = useSWR(token ? ["/api/exercises/facets/", token] : null, ([path, auth]) => apiFetch<Facets>(path as string, { token: auth as string }));
  const exercisePath = useMemo(() => {
    const params = new URLSearchParams({ limit: String(limit), offset: "0" });
    if (query.trim()) params.set("q", query.trim());
    muscles.forEach((value) => params.append("muscles", value));
    equipment.forEach((value) => params.append("equipment", value));
    difficulty.forEach((value) => params.append("difficulty", value));
    category.forEach((value) => params.append("category", value));
    return `/api/exercises/?${params.toString()}`;
  }, [category, difficulty, equipment, limit, muscles, query]);
  const { data: exercises, isLoading } = useSWR(token ? [exercisePath, token] : null, ([path, auth]) => apiFetch<Exercise[]>(path as string, { token: auth as string }), { keepPreviousData: true, revalidateOnFocus: false });
  const { data: folders } = useSWR(token ? ["/api/programs/folders/", token] : null, ([path, auth]) => apiFetch<Folder[]>(path as string, { token: auth as string }));
  const { data: templates } = useSWR(token ? ["/api/programs/templates/", token] : null, ([path, auth]) => apiFetch<Template[]>(path as string, { token: auth as string }));
  const { data: customExercises, mutate: mutateCustomExercises } = useSWR(
    token ? ["/api/exercises/custom/", token] : null,
    ([path, auth]) => apiFetch<CustomExercise[]>(path as string, { token: auth as string }),
    { revalidateOnFocus: false },
  );

  const facetLabel = (options: Facet[] | undefined, value: string) =>
    options?.find((option) => option.value === value)?.label ?? value;
  const normalizedQuery = query.trim().toLocaleLowerCase("ru");
  const customCatalog: Exercise[] = (customExercises ?? [])
    .filter((exercise) => !normalizedQuery || `${exercise.name} ${exercise.description ?? ""}`.toLocaleLowerCase("ru").includes(normalizedQuery))
    .filter((exercise) => !muscles.length || muscles.some((muscle) => exercise.primary_muscles.includes(muscle)))
    .filter((exercise) => !equipment.length || equipment.includes(exercise.equipment))
    .filter((exercise) => !difficulty.length || difficulty.includes(exercise.difficulty))
    .filter((exercise) => !category.length || category.includes(exercise.category))
    .map((exercise) => ({
      id: `custom-${exercise.id}`,
      customExerciseId: exercise.id,
      source: "custom",
      name: exercise.name,
      description: exercise.description,
      target_muscles: exercise.target_muscles,
      primary_muscles: exercise.primary_muscles,
      secondary_muscles: [],
      equipment: facetLabel(facets?.equipment, exercise.equipment),
      difficulty: facetLabel(facets?.difficulty, exercise.difficulty),
      category: facetLabel(facets?.category, exercise.category),
      equipmentValue: exercise.equipment,
      difficultyValue: exercise.difficulty,
      categoryValue: exercise.category,
      photoUrl: exercise.photo_url,
      images: [],
      has_weight: exercise.has_weight,
      has_time: exercise.has_time,
      default_sets: exercise.default_sets,
      default_reps: exercise.default_reps,
      default_weight: exercise.default_weight,
      default_time: exercise.default_time,
      default_rest: exercise.default_rest,
    }));
  const catalogExercises = [...customCatalog, ...(exercises ?? [])];

  const selectedTemplate = templates?.find((template) => String(template.id) === templateId);
  const selectedFolder = folders?.find((folder) => String(folder.id) === folderId);
  const folderTemplates = (templates ?? []).filter((template) => String(template.folder) === folderId);
  const programFolders = (folders ?? []).filter((folder) => (templates ?? []).some((template) => template.folder === folder.id));
  const existingExercises = [...(selectedTemplate?.template_exercises ?? [])].sort((a, b) => (a.sort_order ?? 0) - (b.sort_order ?? 0));
  const wizardItems: SortableExerciseItem[] = exerciseOrder.map((id) => {
    if (id === -1) return { id, name: adding?.name ?? "Новое упражнение" };
    const item = existingExercises.find((exercise) => exercise.id === id);
    return {
      id,
      name: item?.exercise?.name ?? item?.custom_exercise?.name ?? "Упражнение",
    };
  });
  const alreadyAdded = Boolean(adding && existingExercises.some((item) => (
    adding.customExerciseId
      ? item.custom_exercise?.id === adding.customExerciseId
      : item.exercise?.id === adding.id
  )));
  const filterValues: Record<FilterKey, string[]> = { muscle: muscles, equipment, difficulty, category };
  const activeFilters = ([
    ["muscle", facets?.muscles], ["equipment", facets?.equipment], ["difficulty", facets?.difficulty], ["category", facets?.category],
  ] as [FilterKey, Facet[] | undefined][]).flatMap(([key, options]) => {
    return filterValues[key].flatMap((value) => {
      const match = options?.find((option) => option.value === value);
      return match ? [{ key, value, label: match.label }] : [];
    });
  });
  const filtersActive = Boolean(query || activeFilters.length);

  const updateFilter = (key: FilterKey, update: (values: string[]) => string[]) => {
    const setter = ({ muscle: setMuscles, equipment: setEquipment, difficulty: setDifficulty, category: setCategory }[key]);
    setter(update);
    setLimit(PAGE_SIZE);
  };
  const toggleFilter = (key: FilterKey, value: string) => updateFilter(
    key,
    (values) => values.includes(value) ? values.filter((item) => item !== value) : [...values, value],
  );
  const removeFilter = (key: FilterKey, value: string) => updateFilter(key, (values) => values.filter((item) => item !== value));
  const resetFilters = () => {
    setQuery(""); setMuscles([]); setEquipment([]); setDifficulty([]); setCategory([]); setLimit(PAGE_SIZE);
  };
  const openDetails = async (exercise: Exercise) => {
    let images = exercise.images ?? [];
    if (exercise.photoUrl && token) {
      try {
        const response = await fetch(resolveApiUrl(exercise.photoUrl), {
          headers: { Authorization: `Token ${token}` },
        });
        if (response.ok) {
          images = [{ order: 0, path: URL.createObjectURL(await response.blob()) }];
        }
      } catch {
        // The text details remain usable when the private photo cannot be loaded.
      }
    }
    setDetail({
      name: exercise.name,
      sourceId: 0,
      images,
      text: [
        exercise.difficulty && `Сложность: ${exercise.difficulty}`,
        exercise.equipment && `Оборудование: ${exercise.equipment}`,
        (exercise.primary_muscles?.length || exercise.target_muscles) && `Основные мышцы: ${exercise.primary_muscles?.join(", ") || exercise.target_muscles}`,
        exercise.secondary_muscles?.length && `Дополнительные мышцы: ${exercise.secondary_muscles.join(", ")}`,
        exercise.description || "Описание техники пока не заполнено.",
        exercise.common_errors && `Частые ошибки:\n${exercise.common_errors}`,
      ].filter(Boolean).join("\n\n"),
    });
  };
  const closeDetails = () => {
    detail?.images.forEach((image) => {
      if (image.path.startsWith("blob:")) URL.revokeObjectURL(image.path);
    });
    setDetail(null);
  };
  const openAdd = (exercise: Exercise) => {
    setAdding(exercise); setFolderId(""); setTemplateId(""); setExerciseOrder([]); setError(null);
  };
  const selectFolder = (id: number) => { setFolderId(String(id)); setTemplateId(""); setExerciseOrder([]); setError(null); };
  const selectTemplate = (template: Template) => {
    setTemplateId(String(template.id));
    const orderedIds = [...(template.template_exercises ?? [])]
      .sort((a, b) => (a.sort_order ?? 0) - (b.sort_order ?? 0))
      .map((item) => item.id);
    setExerciseOrder([...orderedIds, -1]);
    setError(null);
  };
  const goBack = () => {
    if (templateId) { setTemplateId(""); setExerciseOrder([]); }
    else setFolderId("");
    setError(null);
  };
  const closeAdd = () => { setAdding(null); setFolderId(""); setTemplateId(""); setExerciseOrder([]); setError(null); };

  const addToProgram = async () => {
    const pendingPosition = exerciseOrder.indexOf(-1) + 1;
    if (!token || !adding || !selectedTemplate || pendingPosition < 1) { setError("Выберите программу и день"); return; }
    if (alreadyAdded) { setError("Это упражнение уже есть в выбранном дне"); return; }
    setSaving(true); setError(null);
    try {
      await apiFetch("/api/programs/template-exercises/", {
        method: "POST", token,
        body: JSON.stringify({
          template: selectedTemplate.id,
          ...(adding.customExerciseId
            ? { custom_exercise_id: adding.customExerciseId }
            : { exercise_id: adding.id }),
          sort_order: pendingPosition,
          rep_override: adding.default_reps, set_override: adding.default_sets,
          weight_override: adding.has_weight ? adding.default_weight : null,
          time_override: adding.has_time ? adding.default_time : null,
          rest_override: adding.default_rest, is_active: true,
        }),
      });
      setNotice(`Упражнение добавлено: ${selectedFolder?.name} → ${selectedTemplate.name}`);
      closeAdd();
    } catch (caught) { setError(caught instanceof Error ? caught.message : "Не удалось добавить упражнение"); }
    finally { setSaving(false); }
  };

  const resetCreateForm = () => {
    setCreateOpen(false);
    setCustomName("");
    setCustomDescription("");
    setCustomMuscles([]);
    setCustomEquipment("");
    setCustomDifficulty("");
    setCustomCategory("");
    setCustomPhoto(null);
    setCreateError(null);
  };

  const fillCustomForm = (exercise: CustomExercise) => {
    setCustomName(exercise.name);
    setCustomDescription(exercise.description ?? "");
    setCustomMuscles(exercise.primary_muscles ?? []);
    setCustomEquipment(exercise.equipment);
    setCustomDifficulty(exercise.difficulty);
    setCustomCategory(exercise.category);
    setCustomPhoto(null);
  };

  const openCreate = () => {
    resetCreateForm();
    setCreateOpen(true);
  };
  const openEdit = (exercise: Exercise) => {
    const custom = customExercises?.find((item) => item.id === exercise.customExerciseId);
    if (!custom) {
      setNotice("Не удалось открыть пользовательское упражнение для редактирования.");
      return;
    }
    fillCustomForm(custom);
    setEditError(null);
    setEditingCustom(exercise);
  };
  const openDelete = (exercise: Exercise) => {
    if (!exercise.customExerciseId) return;
    setDeleteError(null);
    setDeletingCustom(exercise);
  };
  const closeEdit = () => {
    setEditingCustom(null);
    setSavingEdit(false);
    resetCreateForm();
  };
  const closeDelete = () => {
    if (deleting) return;
    setDeletingCustom(null);
    setDeleteError(null);
  };
  const extractApiDetail = (caught: unknown) => {
    if (caught instanceof Error) return caught.message;
    return "Операция не удалась";
  };
  const buildCustomBody = () => {
    const body = new FormData();
    body.set("name", customName.trim());
    body.set("description", customDescription.trim());
    customMuscles.forEach((value) => body.append("primary_muscles", value));
    body.set("equipment", customEquipment);
    body.set("difficulty", customDifficulty);
    body.set("category", customCategory);
    if (customPhoto) body.set("photo", customPhoto);
    return body;
  };
  const replaceCustomExercise = (next: CustomExercise) =>
    mutateCustomExercises(
      (customExercises ?? []).map((item) => (item.id === next.id ? next : item)),
      { revalidate: false },
    );

  const saveCustomExercise = async () => {
    if (!token || !editingCustom?.customExerciseId) return;
    if (!customName.trim() || !customMuscles.length || !customEquipment || !customDifficulty || !customCategory) {
      setEditError("Заполните название, мышцы, оборудование, сложность и тип.");
      return;
    }
    setSavingEdit(true);
    setEditError(null);
    try {
      const updated = await apiFetch<CustomExercise>(`/api/exercises/custom/${editingCustom.customExerciseId}/`, {
        method: "PATCH",
        token,
        body: buildCustomBody(),
      });
      await replaceCustomExercise(updated);
      setNotice(`Пользовательское упражнение обновлено: ${updated.name}`);
      closeEdit();
    } catch (caught) {
      setEditError(extractApiDetail(caught) || "Не удалось сохранить упражнение");
    } finally {
      setSavingEdit(false);
    }
  };
  const deleteCustomExercise = async () => {
    if (!token || !deletingCustom?.customExerciseId) return;
    setDeleting(true);
    setDeleteError(null);
    try {
      await apiFetch(`/api/exercises/custom/${deletingCustom.customExerciseId}/`, {
        method: "DELETE",
        token,
      });
      await mutateCustomExercises(
        (customExercises ?? []).filter((item) => item.id !== deletingCustom.customExerciseId),
        { revalidate: false },
      );
      setNotice(`Пользовательское упражнение удалено: ${deletingCustom.name}`);
      setDeletingCustom(null);
    } catch (caught) {
      setDeleteError(extractApiDetail(caught) || "Не удалось удалить упражнение");
    } finally {
      setDeleting(false);
    }
  };

  const createCustomExercise = async () => {
    if (!token || !customName.trim() || !customMuscles.length || !customEquipment || !customDifficulty || !customCategory) {
      setCreateError("Заполните название, мышцы, оборудование, сложность и тип.");
      return;
    }
    const body = buildCustomBody();
    setCreating(true);
    setCreateError(null);
    try {
      const created = await apiFetch<CustomExercise>("/api/exercises/custom/", {
        method: "POST",
        token,
        body,
      });
      await mutateCustomExercises([...(customExercises ?? []), created], { revalidate: false });
      setNotice(`Пользовательское упражнение создано: ${created.name}`);
      resetCreateForm();
    } catch (caught) {
      setCreateError(caught instanceof Error ? caught.message : "Не удалось создать упражнение");
    } finally {
      setCreating(false);
    }
  };

  return (
    <div className="space-y-4 pb-8">
      <section className="rounded-2xl border border-slate-200 bg-gradient-to-br from-white to-primary/5 p-4 shadow-sm dark:border-slate-700 dark:from-slate-900 dark:to-primary/10 sm:p-6">
        <div className="flex items-center justify-between gap-3">
          <div><p className="text-xs font-bold uppercase tracking-[0.18em] text-primary">Путеводитель</p><h1 className="mt-1 text-2xl font-bold text-slate-950 dark:text-white">База упражнений</h1></div>
          <div className="flex items-center gap-2">
            <span className="shrink-0 rounded-full bg-primary/10 px-3 py-1 text-xs font-semibold text-primary">{facets ? facets.total + (customExercises?.length ?? 0) : "—"}</span>
            <button type="button" aria-label="Создать упражнение" onClick={openCreate} className="inline-flex h-11 items-center gap-1.5 rounded-xl bg-primary px-3 text-sm font-semibold text-white shadow-sm">
              <PlusIcon /><span className="hidden sm:inline">Создать</span>
            </button>
          </div>
        </div>
      </section>

      <section className="rounded-2xl border border-slate-200 bg-white p-3 shadow-sm dark:border-slate-700 dark:bg-slate-900">
        <div className="flex gap-2">
          <label className="min-w-0 flex-1"><span className="sr-only">Поиск упражнений</span><input aria-label="Поиск упражнений" value={query} onChange={(event) => { setQuery(event.target.value); setLimit(PAGE_SIZE); }} placeholder="Поиск упражнения" className="form-field h-11 w-full rounded-xl px-3 text-sm" /></label>
          <button type="button" aria-label="Открыть фильтры" onClick={() => setFiltersOpen(true)} className="relative inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-slate-200 bg-slate-50 text-slate-700 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-100">
            <FilterIcon />{activeFilters.length ? <span className="absolute -right-1 -top-1 min-w-5 rounded-full bg-primary px-1 text-[11px] font-bold leading-5 text-white">{activeFilters.length}</span> : null}
          </button>
        </div>
        {activeFilters.length ? <div className="mt-2 flex gap-2 overflow-x-auto pb-1">{activeFilters.map((filter) => <button key={`${filter.key}-${filter.value}`} type="button" onClick={() => removeFilter(filter.key, filter.value)} className="shrink-0 rounded-full bg-primary/10 px-3 py-1.5 text-xs font-semibold text-primary">{filter.label} ×</button>)}</div> : null}
      </section>

      {notice && <div role="status" className="rounded-xl border border-emerald-300 bg-emerald-50 px-4 py-3 text-sm text-emerald-800 dark:border-emerald-500/40 dark:bg-emerald-500/10 dark:text-emerald-200">{notice}</div>}
      {isLoading && !exercises ? <p className="py-10 text-center text-sm text-slate-500">Загружаем упражнения…</p> : catalogExercises.length ? (
        <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-3">
          {catalogExercises.map((exercise) => (
            <article key={exercise.id} className="overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-sm dark:border-slate-700 dark:bg-slate-900">
              {exercise.photoUrl && token ? <PrivatePhoto url={exercise.photoUrl} token={token} alt={exercise.name} /> : exercise.images?.length ? <div className="flex h-48 snap-x snap-mandatory overflow-x-auto overscroll-x-contain bg-slate-100 [scrollbar-width:none] dark:bg-slate-800">{exercise.images.map((image, index) => <div key={`${image.path}-${index}`} className="h-full w-full shrink-0 snap-center"><img src={imageUrl(image.path)} alt={`${exercise.name}, изображение ${index + 1}`} className="h-full w-full object-contain" /></div>)}</div> : <div className="flex h-28 items-center justify-center bg-gradient-to-br from-primary/10 to-slate-100 text-4xl text-primary dark:to-slate-800">↗</div>}
              {exercise.images && exercise.images.length > 1 ? <p className="-mt-6 relative z-[1] mb-2 text-center text-[11px] text-slate-500"><span className="rounded-full bg-white/80 px-2 py-1 dark:bg-slate-900/80">Листайте · {exercise.images.length}</span></p> : null}
              <div className="p-4">
                <div className="flex items-start justify-between gap-3">
                  <div className="min-w-0"><h2 className="text-lg font-bold text-slate-950 dark:text-white">{exercise.name}</h2>{exercise.english_name ? <p className="truncate text-xs text-slate-400">{exercise.english_name}</p> : null}</div>
                  <div className="flex shrink-0 gap-2"><IconButton label={`Информация: ${exercise.name}`} onClick={() => void openDetails(exercise)}><InfoIcon /></IconButton>{exercise.source === "custom" ? <><IconButton label={`Изменить ${exercise.name}`} onClick={() => openEdit(exercise)}><EditIcon /></IconButton><IconButton label={`Удалить ${exercise.name}`} onClick={() => openDelete(exercise)}><TrashIcon /></IconButton></> : null}<IconButton label={`Добавить ${exercise.name} в программу`} onClick={() => openAdd(exercise)} primary><PlusIcon /></IconButton></div>
                </div>
                <div className="mt-3 flex flex-wrap gap-1.5 text-xs">{exercise.primary_muscles?.slice(0, 2).map((item) => <span key={item} className="rounded-full bg-primary/10 px-2 py-1 font-semibold text-primary">{item}</span>)}{exercise.equipment ? <span className="rounded-full bg-slate-100 px-2 py-1 text-slate-600 dark:bg-slate-800 dark:text-slate-300">{exercise.equipment}</span> : null}{exercise.difficulty ? <span className="rounded-full bg-slate-100 px-2 py-1 text-slate-600 dark:bg-slate-800 dark:text-slate-300">{exercise.difficulty}</span> : null}</div>
              </div>
            </article>
          ))}
        </div>
      ) : <div className="rounded-2xl border border-dashed border-slate-300 p-8 text-center dark:border-slate-700"><p className="font-semibold">Ничего не найдено</p><button type="button" className="mt-2 text-sm text-primary" onClick={resetFilters}>Сбросить фильтры</button></div>}
      {exercises?.length === limit && limit < (facets?.total ?? Infinity) ? <div className="text-center"><Button variant="secondary" onClick={() => setLimit((value) => value + PAGE_SIZE)}>Показать ещё</Button></div> : null}

      <Modal
        open={createOpen}
        onClose={resetCreateForm}
        title="Новое упражнение"
        className="max-w-xl"
        footer={
          <>
            <Button variant="secondary" onClick={resetCreateForm}>Отмена</Button>
            <Button onClick={() => void createCustomExercise()} disabled={creating}>
              {creating ? "Создаём…" : "Создать"}
            </Button>
          </>
        }
      >
        <div className="space-y-5">
          <label className="block space-y-1.5">
            <span className="text-sm font-bold">Название</span>
            <input aria-label="Название" value={customName} onChange={(event) => setCustomName(event.target.value)} className="form-field w-full rounded-xl px-3 py-2.5" maxLength={150} />
          </label>
          <label className="block space-y-1.5">
            <span className="text-sm font-bold">Описание</span>
            <textarea aria-label="Описание" value={customDescription} onChange={(event) => setCustomDescription(event.target.value)} className="form-field min-h-24 w-full rounded-xl px-3 py-2.5" />
          </label>
          <ChoiceGroup label="Основные мышцы" options={facets?.muscles ?? []} values={customMuscles} onToggle={(value) => setCustomMuscles((current) => current.includes(value) ? current.filter((item) => item !== value) : [...current, value])} />
          <ChoiceGroup label="Оборудование" options={facets?.equipment ?? []} values={customEquipment ? [customEquipment] : []} onToggle={(value) => setCustomEquipment((current) => current === value ? "" : value)} />
          <ChoiceGroup label="Сложность" options={facets?.difficulty ?? []} values={customDifficulty ? [customDifficulty] : []} onToggle={(value) => setCustomDifficulty((current) => current === value ? "" : value)} />
          <ChoiceGroup label="Тип" options={facets?.category ?? []} values={customCategory ? [customCategory] : []} onToggle={(value) => setCustomCategory((current) => current === value ? "" : value)} />
          <label className="block space-y-1.5">
            <span className="text-sm font-bold">Фото</span>
            <input aria-label="Фото" type="file" accept="image/jpeg,image/png,image/webp" onChange={(event) => setCustomPhoto(event.target.files?.[0] ?? null)} className="block w-full rounded-xl border border-slate-200 bg-slate-50 p-2 text-sm dark:border-slate-700 dark:bg-slate-800" />
            <span className="block text-xs text-slate-500">JPG, PNG или WebP, до 8 МБ.</span>
          </label>
          {createError ? <p className="rounded-xl bg-red-50 px-3 py-2 text-sm text-red-600 dark:bg-red-500/10 dark:text-red-300">{createError}</p> : null}
        </div>
      </Modal>

      <Modal
        open={Boolean(editingCustom)}
        onClose={closeEdit}
        title="Редактировать упражнение"
        description={editingCustom?.name}
        className="max-w-xl"
        footer={
          <>
            <Button variant="secondary" onClick={closeEdit}>Отмена</Button>
            <Button onClick={() => void saveCustomExercise()} disabled={savingEdit}>
              {savingEdit ? "Сохраняем…" : "Сохранить"}
            </Button>
          </>
        }
      >
        <div className="space-y-5">
          <label className="block space-y-1.5">
            <span className="text-sm font-bold">Название</span>
            <input aria-label="Название" value={customName} onChange={(event) => setCustomName(event.target.value)} className="form-field w-full rounded-xl px-3 py-2.5" maxLength={150} />
          </label>
          <label className="block space-y-1.5">
            <span className="text-sm font-bold">Описание</span>
            <textarea aria-label="Описание" value={customDescription} onChange={(event) => setCustomDescription(event.target.value)} className="form-field min-h-24 w-full rounded-xl px-3 py-2.5" />
          </label>
          <ChoiceGroup label="Основные мышцы" options={facets?.muscles ?? []} values={customMuscles} onToggle={(value) => setCustomMuscles((current) => current.includes(value) ? current.filter((item) => item !== value) : [...current, value])} />
          <ChoiceGroup label="Оборудование" options={facets?.equipment ?? []} values={customEquipment ? [customEquipment] : []} onToggle={(value) => setCustomEquipment((current) => current === value ? "" : value)} />
          <ChoiceGroup label="Сложность" options={facets?.difficulty ?? []} values={customDifficulty ? [customDifficulty] : []} onToggle={(value) => setCustomDifficulty((current) => current === value ? "" : value)} />
          <ChoiceGroup label="Тип" options={facets?.category ?? []} values={customCategory ? [customCategory] : []} onToggle={(value) => setCustomCategory((current) => current === value ? "" : value)} />
          <label className="block space-y-1.5">
            <span className="text-sm font-bold">Фото</span>
            <input aria-label="Фото" type="file" accept="image/jpeg,image/png,image/webp" onChange={(event) => setCustomPhoto(event.target.files?.[0] ?? null)} className="block w-full rounded-xl border border-slate-200 bg-slate-50 p-2 text-sm dark:border-slate-700 dark:bg-slate-800" />
            <span className="block text-xs text-slate-500">JPG, PNG или WebP, до 8 МБ. Оставьте пустым, чтобы сохранить текущее фото.</span>
          </label>
          {editError ? <p role="alert" className="rounded-xl bg-red-50 px-3 py-2 text-sm text-red-600 dark:bg-red-500/10 dark:text-red-300">{editError}</p> : null}
        </div>
      </Modal>

      <Modal
        open={Boolean(deletingCustom)}
        onClose={closeDelete}
        title="Удалить упражнение?"
        description={deletingCustom?.name}
        className="max-w-md"
        footer={
          <>
            <Button variant="secondary" onClick={closeDelete} disabled={deleting}>Отмена</Button>
            <Button variant="secondary" onClick={() => void deleteCustomExercise()} disabled={deleting} className="border-red-300 bg-red-50 text-red-600 hover:bg-red-100 focus:ring-red-300 dark:border-red-500/40 dark:bg-red-500/10 dark:text-red-300">
              {deleting ? "Удаляем…" : "Удалить"}
            </Button>
          </>
        }
      >
        <p className="text-sm text-slate-600 dark:text-slate-300">Действие нельзя отменить.</p>
        {deleteError ? <p role="alert" className="mt-3 rounded-xl bg-red-50 px-3 py-2 text-sm text-red-600 dark:bg-red-500/10 dark:text-red-300">{deleteError}</p> : null}
      </Modal>

      <Modal open={filtersOpen} onClose={() => setFiltersOpen(false)} title="Фильтры" className="max-w-xl" footer={<><Button variant="secondary" onClick={resetFilters} disabled={!filtersActive}>Сбросить</Button><Button onClick={() => setFiltersOpen(false)}>Готово</Button></>}>
        <div className="space-y-5"><ChoiceGroup label="Мышцы" options={facets?.muscles ?? []} values={muscles} onToggle={(value) => toggleFilter("muscle", value)} /><ChoiceGroup label="Оборудование" options={facets?.equipment ?? []} values={equipment} onToggle={(value) => toggleFilter("equipment", value)} /><ChoiceGroup label="Сложность" options={facets?.difficulty ?? []} values={difficulty} onToggle={(value) => toggleFilter("difficulty", value)} /><ChoiceGroup label="Тип" options={facets?.category ?? []} values={category} onToggle={(value) => toggleFilter("category", value)} /></div>
      </Modal>

      <ExerciseInfoModal exercise={detail} onClose={closeDetails} />

      <Modal
        open={Boolean(adding)}
        onClose={closeAdd}
        title="Добавить упражнение"
        description={adding?.name}
        className="max-w-xl"
        footer={
          <>
            <Button variant="secondary" onClick={closeAdd}>Отмена</Button>
            {selectedTemplate ? (
              <Button
                onClick={() => void addToProgram()}
                disabled={saving || !exerciseOrder.includes(-1) || alreadyAdded}
              >
                {saving ? "Добавляем…" : "Применить"}
              </Button>
            ) : null}
          </>
        }
      >
        <div className="space-y-4">
          {(selectedFolder || selectedTemplate) ? (
            <div className="rounded-xl bg-slate-100 px-3 py-2 text-sm dark:bg-slate-800">
              {selectedFolder ? <p className="font-semibold text-slate-800 dark:text-slate-100">Программа: {selectedFolder.name}</p> : null}
              {selectedTemplate ? <p className="mt-0.5 text-slate-600 dark:text-slate-300">День: {selectedTemplate.name}</p> : null}
            </div>
          ) : null}

          {folderId ? (
            <button type="button" aria-label="Назад" onClick={goBack} className="inline-flex items-center gap-2 rounded-xl px-2 py-2 text-sm font-semibold text-primary hover:bg-primary/10">
              <span aria-hidden="true">←</span> Назад
            </button>
          ) : null}

          {!folderId ? (
            <fieldset>
              <legend className="mb-3 text-base font-bold">1. Программа</legend>
              <div className="grid gap-2 sm:grid-cols-2">
                {programFolders.map((folder) => (
                  <button key={folder.id} type="button" onClick={() => selectFolder(folder.id)} className="rounded-2xl border border-slate-200 bg-slate-50 p-4 text-left transition hover:border-primary dark:border-slate-700 dark:bg-slate-800">
                    <span className="font-semibold">{folder.name}</span>
                    <span className="mt-1 block text-xs text-slate-500">{(templates ?? []).filter((template) => template.folder === folder.id).length} дн.</span>
                  </button>
                ))}
              </div>
              {!programFolders.length ? <p className="text-sm text-slate-500">Сначала создайте программу и тренировочный день.</p> : null}
            </fieldset>
          ) : null}

          {folderId && !templateId ? (
            <fieldset>
              <legend className="mb-3 text-base font-bold">2. День</legend>
              <div className="grid gap-2 sm:grid-cols-2">
                {folderTemplates.map((template) => (
                  <button key={template.id} type="button" onClick={() => selectTemplate(template)} className="rounded-2xl border border-slate-200 bg-slate-50 p-4 text-left transition hover:border-primary dark:border-slate-700 dark:bg-slate-800">
                    <span className="font-semibold">{template.name}</span>
                    <span className="mt-1 block text-xs text-slate-500">{template.template_exercises?.length ?? 0} упр.</span>
                  </button>
                ))}
              </div>
            </fieldset>
          ) : null}

          {selectedTemplate ? (
            <fieldset>
              <legend className="text-base font-bold">3. Порядок упражнений</legend>
              <p className="mt-1 text-xs text-slate-500">Новое упражнение добавлено в конец. Удерживайте ≡ и перетащите его при необходимости.</p>
              <SortableExerciseList items={wizardItems} onReorder={setExerciseOrder} />
            </fieldset>
          ) : null}

          {alreadyAdded ? <p className="text-sm text-amber-700 dark:text-amber-300">Это упражнение уже есть в выбранном дне.</p> : null}
          {error ? <p className="rounded-xl bg-red-50 px-3 py-2 text-sm text-red-600 dark:bg-red-500/10 dark:text-red-300">{error}</p> : null}
        </div>
      </Modal>
    </div>
  );
};
