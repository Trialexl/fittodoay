"use client";

import { useEffect } from "react";
import { useRouter } from "next/navigation";

import { SocialPage } from "@/components/social/SocialPage";
import { useAuth } from "@/state/AuthContext";

export default function SocialRoute() {
  const router = useRouter();
  const { user, loading } = useAuth();

  useEffect(() => {
    if (!loading && !user) router.replace("/");
  }, [loading, router, user]);

  if (!user) return null;
  return <SocialPage />;
}
