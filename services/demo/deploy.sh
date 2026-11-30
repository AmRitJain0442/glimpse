#!/usr/bin/env bash
# Builds the landing site, stages it (and the signed demo APK, if built) and deploys the Glimpse demo
# to Cloud Run. Contains no secrets: Vertex AI access is the runtime service account's own identity.
#
#   PROJECT=<gcp project> REGION=asia-south1 ./services/demo/deploy.sh [path/to/glimpse-demo.apk]
set -euo pipefail
PROJECT="${PROJECT:?set PROJECT}"
REGION="${REGION:-asia-south1}"
SERVICE=glimpse-demo
RUNTIME_SA="glimpse-demo-runtime@${PROJECT}.iam.gserviceaccount.com"
here="$(cd "$(dirname "$0")" && pwd)"
repo="$(cd "$here/../.." && pwd)"

(cd "$repo/web" && npm run build)
rm -rf "$here/site" "$here/downloads"
cp -r "$repo/web/dist" "$here/site"
mkdir -p "$here/downloads"

# The APK goes to a public Cloud Storage bucket: Cloud Run can't send responses over 32 MB.
BUCKET="${BUCKET:-${PROJECT}-glimpse-demo}"
APK_ENV=""
if [[ -n "${1:-}" ]]; then
  gcloud storage buckets describe "gs://$BUCKET" --project "$PROJECT" >/dev/null 2>&1 || {
    gcloud storage buckets create "gs://$BUCKET" --project "$PROJECT" --location "$REGION" --uniform-bucket-level-access
    gcloud storage buckets add-iam-policy-binding "gs://$BUCKET" --member allUsers --role roles/storage.objectViewer --format=none
  }
  gcloud storage cp "$1" "gs://$BUCKET/glimpse-demo.apk" \
    --content-type application/vnd.android.package-archive --cache-control "public, max-age=300" \
    --content-disposition 'attachment; filename="glimpse-demo.apk"'
  APK_ENV=",APK_URL=https://storage.googleapis.com/$BUCKET/glimpse-demo.apk,APK_SHA256=$(sha256sum "$1" | cut -d' ' -f1),APK_BYTES=$(stat -c %s "$1")"
fi

# Refuse to ship anything that looks like a credential.
if grep -rIlE 'AIza[0-9A-Za-z_-]{30,}|-----BEGIN (RSA |EC )?PRIVATE KEY|"private_key"|ya29\.[0-9A-Za-z_-]{20,}' "$here/site" "$here"/*.py; then
  echo "Credential-like string found in the deploy bundle. Aborting." >&2; exit 1
fi

gcloud run deploy "$SERVICE" --project "$PROJECT" --region "$REGION" --source "$here" \
  --service-account "$RUNTIME_SA" \
  --set-env-vars "GOOGLE_CLOUD_PROJECT=${PROJECT},VERTEX_LOCATION=global${APK_ENV}" --clear-secrets \
  --allow-unauthenticated --max-instances 3 --concurrency 40 --cpu 1 --memory 512Mi --timeout 120 --quiet
