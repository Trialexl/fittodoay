#!/usr/bin/env bash
set -Eeuo pipefail

APP_DIR="$(CDPATH= cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
SUDO="${SUDO:-sudo}"

if [ "$(id -u)" -eq 0 ]; then
  SUDO=""
fi

cd "$APP_DIR"

if [ ! -f "docker-compose.yml" ] || [ ! -f "docker-compose.prod.yml" ]; then
  echo "ERROR: docker-compose.yml or docker-compose.prod.yml was not found in $APP_DIR" >&2
  exit 1
fi

if [ ! -f ".env" ]; then
  echo "ERROR: .env was not found. Create it from .env.example before deploy:" >&2
  echo "  cp .env.example .env" >&2
  echo "  edit .env: DOMAIN, PUBLIC_APP_URL, LETSENCRYPT_EMAIL, BACKEND_IMAGE, FRONTEND_IMAGE, NEXT_SERVER_ACTIONS_ENCRYPTION_KEY, DJANGO_ALLOWED_HOSTS, DJANGO_CORS_ALLOWED_ORIGINS, DJANGO_CSRF_TRUSTED_ORIGINS" >&2
  exit 1
fi

if ! command -v git >/dev/null 2>&1; then
  echo "ERROR: git is not installed" >&2
  exit 1
fi

if ! command -v docker >/dev/null 2>&1; then
  echo "ERROR: docker is not installed" >&2
  exit 1
fi

if ! git diff --quiet || ! git diff --cached --quiet; then
  echo "ERROR: local tracked files have changes. Commit, stash, or revert them before update." >&2
  git status --short
  exit 1
fi

compose() {
  $SUDO docker compose -f docker-compose.yml -f docker-compose.prod.yml "$@"
}

run_git_pull() {
  if [ -w "$APP_DIR/.git" ]; then
    git pull --ff-only
  else
    $SUDO git pull --ff-only
  fi
}

dk() { $SUDO docker "$@"; }
exec 9<"$APP_DIR"
flock -n 9 || { echo 'Deployment already in progress' >&2; exit 1; }
[[ $(git branch --show-current) == main ]]
trap 'echo "Update stopped at line $LINENO; inspect compose ps and logs before retrying" >&2' ERR

running_image() {
  local cid
  cid=$(compose ps -q "$1") || return 1
  if [[ -n $cid ]]; then dk inspect -f '{{.Image}}' "$cid"; fi
}

backend_ready() {
  local attempt
  for attempt in {1..25}; do
    if compose exec -T backend python manage.py migrate --check && compose exec -T backend python manage.py check; then
      return 0
    fi
    sleep 2
  done
  return 1
}

verify() {
  local s cid expected origin url code attempt ok
  backend_ready
  origin=$(compose exec -T frontend printenv NEXT_PUBLIC_API_URL)
  [[ $origin =~ ^https://[a-zA-Z0-9.-]+(:[0-9]+)?/?$ ]] || return 1
  for url in workout social .well-known/oauth-protected-resource/mcp api/social/feed/; do
    expected=200
    if [[ $url == api/* ]]; then expected=401; fi
    for attempt in {1..15}; do
      code=$(curl -sS -o /dev/null -w '%{http_code}' --max-time 5 "${origin%/}/$url") || code=000
      if [[ $code == "$expected" ]]; then break; fi
      sleep 2
    done
    echo "$url: $code"
    [[ $code == "$expected" ]] || return 1
  done
  for s in backend technique-worker frontend; do
    ok=false
    for attempt in {1..15}; do
      cid=$(compose ps -q "$s")
      if [[ -n $cid && $(dk inspect -f '{{.State.Status}}:{{.RestartCount}}' "$cid") == running:0 && $(running_image "$s") == "${target[${s/technique-worker/backend}]}" ]]; then
        if [[ $s != technique-worker ]] || dk top "$cid" -eo pid,args | grep -F 'manage.py process_technique_reviews'; then ok=true; break; fi
      fi
      sleep 2
    done
    [[ $ok == true ]] || return 1
  done
}

run_git_pull
compose config -q
declare -A current ref target
for s in backend frontend technique-worker; do
  current[$s]=$(running_image "$s")
  [[ -n ${current[$s]} ]]
done
for s in backend frontend; do
  ref[$s]=$(compose config --images | awk -v r="trialexl/fittodoay-$s:" 'index($0,r) && !found {print; found=1}')
  [[ $? == 0 && -n ${ref[$s]} ]]
  ref[$s]=${ref[$s]#docker.io/}
  [[ ${ref[$s]} == trialexl/fittodoay-$s:* ]]
done
compose pull backend technique-worker frontend
for s in backend frontend; do
  target[$s]=$(dk image inspect -f '{{.Id}}' "${ref[$s]}")
done
rotate=false
if [[ ${current[backend]} != "${target[backend]}" || ${current[frontend]} != "${target[frontend]}" || ${current[technique-worker]} != "${target[backend]}" ]]; then
  rotate=true
  previous_backend=${current[backend]}
  if [[ ${current[technique-worker]} != "${current[backend]}" && ${current[technique-worker]} != "${target[backend]}" ]]; then
    previous_backend=${current[technique-worker]}
  fi
  keep=rollback-${previous_backend:7:12}-${current[frontend]:7:12}
  dk tag "$previous_backend" "trialexl/fittodoay-backend:$keep"
  dk tag "${current[frontend]}" "trialexl/fittodoay-frontend:$keep"
fi
up() { compose up -d --no-deps --no-build --pull never "$@"; }
up backend
backend_ready
up technique-worker frontend
verify
if $rotate; then
  tags=$(dk image ls --format '{{.Repository}}:{{.Tag}}')
  while read -r tag; do
    if [[ $tag =~ ^trialexl/fittodoay-(backend|frontend):rollback-[a-f0-9]+(-[a-f0-9]+)?$ && ${tag##*:} != "$keep" ]]; then
      dk image rm "$tag"
    fi
  done <<< "$tags"
fi
compose ps
echo '==> Update finished'
