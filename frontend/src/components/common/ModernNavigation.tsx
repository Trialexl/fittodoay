'use client';

import Link from 'next/link';
import { BrandMark } from './BrandMark';
import { usePathname } from 'next/navigation';
import { useAuth } from '@/state/AuthContext';
import { useMotivation } from '../social/motivation';
import useSWR from 'swr';
import { apiFetch } from '@/lib/api';
import { SocialAvatar } from '@/components/social/SocialAvatar';


const destinations = [
  { href: '/workout', label: 'Тренировка', icon: 'workout' },
  { href: '/programs', label: 'Программы', icon: 'programs' },
  { href: '/analytics', label: 'Аналитика', icon: 'analytics' },
  { href: '/assistant', label: 'Помощник', icon: 'assistant' },
  { href: '/social', label: 'Сообщество', icon: 'social' },
] as const;

type IconName =
  | (typeof destinations)[number]['icon']
  | 'settings'
  | 'connect'
  | 'feedback'
  | 'logout';
export function AppIcon({ name }: { name: IconName }) {
  const paths: Record<IconName, React.ReactNode> = {
    workout: (
      <>
        <path d="M6 8v8m12-8v8M3 10v4m18-4v4M6 12h12" />
        <path d="M8 4h8" />
      </>
    ),
    programs: (
      <>
        <rect x="4" y="4" width="16" height="16" rx="3" />
        <path d="M9 4v16m0-10h11" />
      </>
    ),
    analytics: (
      <>
        <path d="M4 4v16h16M8 15l4-5 4 2 4-7" />
      </>
    ),
    assistant: (
      <>
        <path d="m12 3 2.5 6.5L21 12l-6.5 2.5L12 21l-2.5-6.5L3 12l6.5-2.5L12 3Z" />
      </>
    ),
    social: (
      <>
        <circle cx="9" cy="9" r="3" />
        <circle cx="17" cy="10" r="2.5" />
        <path d="M3.5 20a5.5 5.5 0 0 1 11 0M14 16a4.5 4.5 0 0 1 6.5 4" />
      </>
    ),
    settings: (
      <>
        <path d="M4 7h16M4 17h16" />
        <circle cx="9" cy="7" r="3" />
        <circle cx="15" cy="17" r="3" />
      </>
    ),
    connect: (
      <>
        <path d="m8 14 6-6M8 7l2-2a5 5 0 0 1 7 7l-2 2M16 17l-2 2a5 5 0 0 1-7-7l2-2" />
      </>
    ),
    feedback: (
      <>
        <path d="M20 11a8 8 0 0 1-8 8H5l-3 2V11a9 9 0 0 1 18 0Z" />
        <path d="M8 10h8m-8 4h5" />
      </>
    ),
    logout: (
      <>
        <path d="M10 4H5v16h5m4-12 4 4-4 4m-4-4h11" />
      </>
    ),
  };
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.7"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      {paths[name]}
    </svg>
  );
}

export function ModernNavigation({
  onAppearance,
  onFeedback,
  onMcp,
}: {
  onAppearance: () => void;
  onFeedback: () => void;
  onMcp: () => void;
}) {
  const { user, logout } = useAuth();
  const { unread, appNavigation, isDestinationActive } = useNavigation();
  const active = destinations.find((destination) => isDestinationActive(destination.href));
  const displayName = user?.first_name || user?.email || 'Пользователь';
  const brand = <BrandMark variant="inline" />;
  return (
    <>
      <header className="modern-topbar">
        <Link
          href={user ? '/workout' : '/'}
          className="modern-mobile-brand"
          aria-label="fitTODOay — главная"
        >
          {brand}
        </Link>
        <div className="modern-location">
          <span>Личное пространство</span>
          <strong>{active?.label ?? 'fitTODOay'}</strong>
        </div>
        <div className="modern-topbar-actions">
          {user && (
            <SocialAvatar size="sm" className="modern-avatar" displayName={displayName} avatarUrl={user.avatar_url} />
          )}
          <button
            type="button"
            className="modern-icon-button"
            onClick={onAppearance}
            aria-label="Настройки оформления"
            title="Настройки оформления"
          >
            <AppIcon name="settings" />
          </button>
          {!user && (
            <Link href="/" className="modern-text-link">
              Войти
            </Link>
          )}
        </div>
      </header>
      {appNavigation && (
        <>
          <aside className="modern-sidebar" aria-label="Боковая панель">
            <Link
              href="/workout"
              className="modern-brand"
              aria-label="fitTODOay — тренировка"
            >
              <span className="modern-brand-symbol">
                <AppIcon name="workout" />
              </span>
              {brand}
            </Link>
            <p className="modern-nav-caption">ТВОЙ РИТМ. ТВОЙ ПРОГРЕСС.</p>
            <nav className="modern-desktop-nav" aria-label="Основная навигация">
              {destinations.map((item) => (
                <Link
                  key={item.href}
                  href={item.href}
                  aria-current={isDestinationActive(item.href) ? 'page' : undefined}
                  aria-label={item.icon === 'social' && unread > 0 ? `Сообщество, ${unread} непрочитанных` : undefined}
                  className="modern-nav-link"
                >
                  <AppIcon name={item.icon} />
                  <span>{item.label}</span>
                  {item.icon === 'social' && unread > 0 && <span className="ml-auto rounded-full bg-primary px-2 py-0.5 text-[10px] text-white">{unread}</span>}
                  {isDestinationActive(item.href) && <span className="modern-active-dot" />}
                </Link>
              ))}
            </nav>
            <div className="modern-sidebar-footer">
              <button type="button" onClick={onAppearance} className="modern-nav-link">
                <AppIcon name="settings" />
                <span>Оформление</span>
              </button>
              <button type="button" onClick={onMcp} className="modern-nav-link">
                <AppIcon name="connect" />
                <span>Подключить MCP</span>
              </button>
              <button type="button" onClick={onFeedback} className="modern-nav-link">
                <AppIcon name="feedback" />
                <span>Обратная связь</span>
              </button>
              <div className="modern-account">
                <SocialAvatar size="sm" className="modern-avatar" displayName={displayName} avatarUrl={user?.avatar_url} />
                <span className="modern-account-name">
                  <strong>{user?.first_name || 'Мой аккаунт'}</strong>
                  <span>{user?.email}</span>
                </span>
                <button
                  type="button"
                  onClick={logout}
                  className="modern-icon-button"
                  aria-label="Выйти из аккаунта"
                  title="Выйти"
                >
                  <AppIcon name="logout" />
                </button>
              </div>
            </div>
          </aside>
          <MobileLinks unread={unread} isDestinationActive={isDestinationActive} />
          <details className="modern-mobile-more">
            <summary aria-label="Меню аккаунта">Ещё <span aria-hidden="true">⌄</span></summary>
            <div>
              <p>{user?.email}</p>
              <button type="button" onClick={onMcp}>
                Подключить MCP
              </button>
              <button type="button" onClick={onFeedback}>
                Обратная связь
              </button>
              <button type="button" onClick={logout}>
                Выйти
              </button>
            </div>
          </details>
        </>
      )}
    </>
  );
}

function useNavigation() {
  const pathname = usePathname();
  const { user, token } = useAuth();
  const { data: notifications } = useSWR<{ unread_count?: number }>(
    user && token ? '/api/social/notifications/' : null,
    (path: string) => apiFetch(path, { token }),
  );
  const { invites } = useMotivation();
  const unread = (notifications?.unread_count ?? 0) + invites.length;
  const publicPage = ['/', '/login', '/register', '/onboarding'].includes(pathname);
  const appNavigation = Boolean(user && !publicPage);
  const isDestinationActive = (href: string) =>
    pathname === href ||
    pathname.startsWith(`${href}/`) ||
    (href === '/assistant' && pathname === '/technique-review');
  return { unread, appNavigation, isDestinationActive };
}

export function ClassicBottomNavigation() {
  const nav = useNavigation();
  return nav.appNavigation ? <MobileLinks {...nav} /> : null;
}

function MobileLinks({
  unread,
  isDestinationActive,
}: Pick<ReturnType<typeof useNavigation>, 'unread' | 'isDestinationActive'>) {
  const mobileLabels = {
    workout: 'Сегодня',
    programs: 'Планы',
    analytics: 'Прогресс',
    assistant: 'Помощник',
    social: 'Сообщество',
  };
  return (
    <nav className="modern-bottom-nav" aria-label="Основная навигация">
      {destinations.map((item) => (
        <Link
          key={item.href}
          href={item.href}
          aria-label={
            item.icon === 'social' && unread > 0
              ? `Сообщество, ${unread} непрочитанных`
              : undefined
          }
          aria-current={isDestinationActive(item.href) ? 'page' : undefined}
        >
          <span className="relative">
            {item.icon === 'social' && unread > 0 && (
              <b className="absolute -right-1 -top-1 rounded-full bg-rose-600 px-1 text-[10px] text-white">
                {unread}
              </b>
            )}
            <AppIcon name={item.icon} />
          </span>
          <span>{mobileLabels[item.icon]}</span>
        </Link>
      ))}
    </nav>
  );
}
