"use client";

import { ReactNode, useEffect, useState } from "react";
import clsx from "clsx";
import {
  closestCenter,
  DndContext,
  DragEndEvent,
  MouseSensor,
  TouchSensor,
  useSensor,
  useSensors,
} from "@dnd-kit/core";
import {
  arrayMove,
  SortableContext,
  useSortable,
  verticalListSortingStrategy,
} from "@dnd-kit/sortable";
import { CSS } from "@dnd-kit/utilities";

export type SortableExerciseItem = {
  id: number;
  name: string;
  inactive?: boolean;
};

export const SortableExerciseList = ({
  items,
  onReorder,
  onEdit,
  disabled = false,
  emptyMessage = "Нет упражнений",
}: {
  items: SortableExerciseItem[];
  onReorder: (orderedIds: number[]) => void;
  onEdit?: (exerciseId: number) => void;
  disabled?: boolean;
  emptyMessage?: string;
}) => {
  const [orderedItems, setOrderedItems] = useState(items);
  useEffect(() => setOrderedItems(items), [items]);
  const sensors = useSensors(
    useSensor(MouseSensor, { activationConstraint: { distance: 6 } }),
    useSensor(TouchSensor, { activationConstraint: { delay: 150, tolerance: 8 } }),
  );

  if (!items.length) return <p className="mt-3 text-xs text-slate-400">{emptyMessage}</p>;

  return (
    <DndContext
      sensors={sensors}
      collisionDetection={closestCenter}
      onDragEnd={(event: DragEndEvent) => {
        const { active, over } = event;
        if (!over || active.id === over.id) return;
        const activeIndex = orderedItems.findIndex((item) => item.id === Number(active.id));
        const overIndex = orderedItems.findIndex((item) => item.id === Number(over.id));
        if (activeIndex === -1 || overIndex === -1) return;
        const nextItems = arrayMove(orderedItems, activeIndex, overIndex);
        setOrderedItems(nextItems);
        onReorder(nextItems.map((item) => item.id));
      }}
    >
      <SortableContext items={orderedItems.map((item) => item.id)} strategy={verticalListSortingStrategy}>
        <div className="mt-3 space-y-2">
          {orderedItems.map((exercise) => (
            <SortableExerciseRow
              key={exercise.id}
              exercise={exercise}
              disabled={disabled}
              action={onEdit ? <EditButton onClick={() => onEdit(exercise.id)} /> : undefined}
            />
          ))}
        </div>
      </SortableContext>
    </DndContext>
  );
};

const SortableExerciseRow = ({
  exercise,
  disabled,
  action,
}: {
  exercise: SortableExerciseItem;
  disabled: boolean;
  action?: ReactNode;
}) => {
  const { attributes, listeners, setNodeRef, transform, transition, isDragging } = useSortable({
    id: exercise.id,
    disabled,
  });
  return (
    <div
      ref={setNodeRef}
      style={{ transform: CSS.Transform.toString(transform), transition }}
      className={clsx(
        "flex items-center justify-between rounded-2xl border px-3 py-2",
        isDragging
          ? "border-primary bg-white shadow-lg dark:bg-slate-800"
          : "border-slate-100 bg-white dark:border-slate-700 dark:bg-slate-800",
      )}
    >
      <div className="flex min-w-0 items-center gap-2">
        <button
          type="button"
          aria-label={`Перетащить ${exercise.name}`}
          className="touch-none p-2 text-lg text-slate-400 transition hover:text-slate-600"
          {...attributes}
          {...listeners}
        >
          ≡
        </button>
        <p className={clsx("min-w-0 text-sm font-medium", exercise.inactive ? "text-slate-400" : "text-slate-800 dark:text-slate-100")}>
          {exercise.name}
          {exercise.inactive ? <span className="ml-2 text-[11px] uppercase tracking-wide">не активен</span> : null}
        </p>
      </div>
      {action}
    </div>
  );
};

const EditButton = ({ onClick }: { onClick: () => void }) => (
  <button
    type="button"
    title="Редактировать"
    aria-label="Редактировать"
    className="rounded-full p-2 text-primary transition hover:bg-slate-100 dark:hover:bg-slate-700"
    onClick={onClick}
  >
    <svg viewBox="0 0 20 20" className="h-4 w-4" fill="none" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
      <path d="M4 14.5V17h2.5L15 8.5 11.5 5 3 13.5v1zM10.5 6l3.5 3.5" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  </button>
);
