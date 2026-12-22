"use client";
import { inviteId } from "@/components/social/inviteId";

import { useEffect } from "react";
import { useRouter } from "next/navigation";

import { SocialPage } from "@/components/social/SocialPage";
import { useAuth } from "@/state/AuthContext";

export default function SocialRoute() {
  const router = useRouter();
  const { user, loading } = useAuth();

  useEffect(() => {
    if (!loading && !user) {const id=inviteId(new URLSearchParams(location.search));router.replace(id?`/?invite=${id}`:"/");}
  }, [loading, router, user]);

  if (!user) return null;
  return <SocialPage />;
}