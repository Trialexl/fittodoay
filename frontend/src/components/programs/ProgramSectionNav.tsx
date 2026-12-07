"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import clsx from "clsx";

const items = [
  { href: "/programs", label: "Мои программы" },
  { href: "/programs/catalog", label: "База упражнений" },
];

export const ProgramSectionNav = () => {
  const pathname = usePathname();
  return (
    <nav aria-label="Раздел программ" className="inline-flex max-w-full gap-1 overflow-x-auto rounded-2xl border border-slate-200 bg-white p-1 shadow-sm dark:border-slate-700 dark:bg-slate-900">
      {items.map((item) => {
        const active = pathname === item.href;
        return (
          <Link
            key={item.href}
            href={item.href}
            aria-current={active ? "page" : undefined}
            className={clsx(
              "whitespace-nowrap rounded-xl px-4 py-2 text-sm font-semibold transition",
              active ? "bg-primary text-white shadow-sm" : "text-slate-600 hover:bg-primary/10 hover:text-primary dark:text-slate-300",
            )}
          >
            {item.label}
          </Link>
        );
      })}
    </nav>
  );
};
