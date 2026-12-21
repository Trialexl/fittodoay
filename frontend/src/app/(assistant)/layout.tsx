"use client";

import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useEffect, useState, type ReactNode } from "react";
import { useAuth } from "@/state/AuthContext";
import { AssistantChat } from "@/components/programs/ProgramBoard";
import ProgramWizard from "./ProgramWizard";
import TechniqueReview from "./TechniqueReview";

const sections = [
  { href: "/assistant", label: "Чат", Panel: AssistantChat },
  { href: "/technique-review", label: "Проверка техники", Panel: TechniqueReview },
  { href: "/assistant/program", label: "Создать программу", Panel: ProgramWizard },
];

// Keep visited panels mounted across sibling routes, including browser Back/Forward.
function AssistantPanels() {
  const pathname = usePathname();
  const [visited, setVisited] = useState([pathname]);
  useEffect(() => {
    setVisited((paths) => paths.includes(pathname) ? paths : [...paths, pathname]);
  }, [pathname]);

  return (
    <div className="mx-auto max-w-6xl space-y-4">
      <nav aria-label="Помощник" className="flex gap-1 rounded-2xl bg-surface p-1">
        {sections.map(({ href, label }) => (
          <Link key={href} href={href} aria-current={pathname === href ? "page" : undefined}
            className="flex min-h-11 flex-1 items-center justify-center rounded-xl px-1 text-center text-sm font-medium hover:bg-primary/10 aria-[current=page]:bg-primary aria-[current=page]:text-white">
            {label}
          </Link>
        ))}
      </nav>
      {sections.map(({ href, Panel }) => (pathname === href || visited.includes(href)) && (
        <div key={href} hidden={pathname !== href}><Panel /></div>
      ))}
    </div>
  );
}

export default function AssistantLayout({ children }: { children?: ReactNode }) {
  const { user, loading } = useAuth();
  const router = useRouter();
  useEffect(() => {
    if (!loading && !user) router.replace("/");
  }, [loading, user, router]);
  return <>{user && <AssistantPanels key={user.id} />}{children}</>;
}
