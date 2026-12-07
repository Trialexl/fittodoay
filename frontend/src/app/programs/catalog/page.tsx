"use client";

import { useEffect } from "react";
import { useRouter } from "next/navigation";

import { ExerciseCatalog } from "@/components/exercises/ExerciseCatalog";
import { ProgramSectionNav } from "@/components/programs/ProgramSectionNav";
import { useAuth } from "@/state/AuthContext";

export default function ExerciseCatalogPage() {
  const router = useRouter();
  const { user, loading } = useAuth();

  useEffect(() => {
    if (!loading && !user) router.replace("/");
  }, [loading, router, user]);

  if (!user) return null;

  return (
    <div className="space-y-5">
      <ProgramSectionNav />
      <ExerciseCatalog />
    </div>
  );
}
