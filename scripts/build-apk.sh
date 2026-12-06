#!/bin/bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
ORIG_PWD="$(pwd)"

OFFICIAL_PACKAGE_ID="com.neiropay.seeker"
COMMUNITY_PACKAGE_ID="com.neiropay.seeker.community"
DEFAULT_MANAGED_RPC="https://rpc.neiropay.app"
KORA_COMMIT="5ab6494af08129a2de878c72aa51deacb40615e6"

usage() {
  cat <<'EOF'
NPN Kora for Seeker — Turnkey APK Builder, Signer & Installer

Usage:
  scripts/build-apk.sh [options]

Quickstart (Community / Self-Signed Build):
  # 1. Create a personal PKCS12 RSA-3072 signing keystore (chmod 600)
  scripts/build-apk.sh --init-keystore ~/npn-community.p12 --community

  # 2. Build, sign, verify, and install with your own HTTPS Solana mainnet RPC
  scripts/build-apk.sh \
    --keystore ~/npn-community.p12 \
    --community \
    --rpc https://mainnet.helius-rpc.com/?api-key=YOUR_KEY \
    --install

  # Or initialize a new keystore AND build in one command:
  scripts/build-apk.sh \
    --init-keystore ~/npn-community.p12 \
    --community \
    --rpc https://mainnet.helius-rpc.com/?api-key=YOUR_KEY

  # Fast UI / APK rebuild reusing existing libneiro_seeker.so:
  scripts/build-apk.sh --keystore ~/npn-community.p12 --community --skip-native

Options:
  --prepare-kora            Fetch the pinned upstream and apply the Android patch, then exit.
  --init-keystore <path>    Generate a new PKCS12 RSA-3072 keystore (chmod 600) and
                            print its SHA-256 certificate digest. Exits after creation
                            unless build options are also passed.
  --keystore <path>         Path to signing keystore (.p12 / .jks / .keystore).
                            Falls back to APK_KEYSTORE or signing.properties.
  --alias <name>            Key alias inside the keystore (auto-detected if keystore
                            has a single key; defaults to npn-community / npn-release).
  --pass-env <VAR>          Name of env var containing the keystore password (default:
                            APK_PASS). Prompts securely if interactive and unset.
  --key-pass-env <VAR>      Optional env var name for a separate key password.
  --dname <dn>              Certificate Distinguished Name used with --init-keystore.
  --community               Community build preset: sets package ID to
                            com.neiropay.seeker.community (unless --package-id is set).
  --package-id <id>         Android applicationId (default: com.neiropay.seeker, or
                            com.neiropay.seeker.community with --community).
  --rpc <https://...>       Bake a custom default HTTPS Solana mainnet RPC into
                            BuildConfig.DEFAULT_RPC_URL.
  --official-signer <hex>   Bake expected official 64-char SHA-256 cert digest into
                            BuildConfig.OFFICIAL_SIGNER_SHA256 (official releases).
  --version-code <int>      Override Android versionCode (default: 27).
  --version-name <str>      Override Android versionName (default: 0.22.3).
  --output <path>           Output APK path (default: mobile/build/NPN-Kora-Seeker.apk).
  --skip-native             Skip Rust native build and reuse existing libneiro_seeker.so.
  --install                 Install signed APK onto a connected Seeker via adb install -r.
  --build                   Force building immediately when combined with --init-keystore.
  -h, --help                Show this help message and exit.

Security Note:
  The free Managed RPC (https://rpc.neiropay.app) requires Android Hardware Key
  Attestation on a genuine locked Seeker. By default (ALLOW_COMMUNITY_BUILDS=false),
  the gateway admits only official signed com.neiropay.seeker releases; when a
  gateway opts into ALLOW_COMMUNITY_BUILDS=true, community-signed Seeker builds
  are admitted under strict feePayer==payer enforcement and tighter hourly/daily
  quotas. For dedicated quota, pass --rpc https://... or configure Settings.
EOF
}

die() {
  echo "Error: $*" >&2
  exit 1
}

warn() {
  echo "Warning: $*" >&2
}

info() {
  echo "==> $*"
}

resolve_user_path() {
  local p="$1"
  case "$p" in
    /*) printf '%s\n' "$p" ;;
    ~/*) printf '%s/%s\n' "$HOME" "${p#~/}" ;;
    *) printf '%s/%s\n' "$ORIG_PWD" "$p" ;;
  esac
}

validate_env_name() {
  local name="$1"
  if [[ ! "$name" =~ ^[A-Za-z_][A-Za-z0-9_]*$ ]]; then
    die "Invalid environment variable name: '$name'"
  fi
}

discover_java_home() {
  if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ] && [ -x "$JAVA_HOME/bin/keytool" ]; then
    export JAVA_HOME
    return 0
  fi

  local candidate=""
  if [ -x "/usr/libexec/java_home" ]; then
    candidate="$(/usr/libexec/java_home -v 17 2>/dev/null || true)"
    if [ -n "$candidate" ] && [ -x "$candidate/bin/java" ] && [ -x "$candidate/bin/keytool" ]; then
      JAVA_HOME="$candidate"
      export JAVA_HOME
      return 0
    fi
  fi

  local patterns=(
    "$HOME/.gradle/jdks"/*/jdk-17*/Contents/Home
    "$HOME/.gradle/jdks"/*/jdk-17*
    "$HOME/.gradle/jdks"/*17*/Contents/Home
    "$HOME/.gradle/jdks"/*17*
    "/Library/Java/JavaVirtualMachines"/*17*/Contents/Home
    "/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"
    "/usr/local/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"
    "/usr/lib/jvm"/java-17-openjdk*
    "/usr/lib/jvm"/temurin-17*
  )
  shopt -s nullglob
  for candidate in "${patterns[@]}"; do
    if [ -d "$candidate" ] && [ -x "$candidate/bin/java" ] && [ -x "$candidate/bin/keytool" ]; then
      JAVA_HOME="$candidate"
      export JAVA_HOME
      shopt -u nullglob
      return 0
    fi
  done
  shopt -u nullglob

  die "JDK 17 not found. Install JDK 17 or set JAVA_HOME."
}

discover_android_home() {
  if [ -n "${ANDROID_HOME:-}" ] && [ -d "$ANDROID_HOME" ]; then
    export ANDROID_HOME
    return 0
  fi
  if [ -n "${ANDROID_SDK_ROOT:-}" ] && [ -d "$ANDROID_SDK_ROOT" ]; then
    ANDROID_HOME="$ANDROID_SDK_ROOT"
    export ANDROID_HOME
    return 0
  fi

  local candidates=(
    "$REPO_ROOT/../sdk"
    "$HOME/Library/Android/sdk"
    "$HOME/Android/Sdk"
    "$HOME/android-sdk"
    "/opt/android-sdk"
    "/usr/local/share/android-sdk"
  )
  local candidate=""
  for candidate in "${candidates[@]}"; do
    if [ -d "$candidate/platforms" ] || [ -d "$candidate/build-tools" ]; then
      ANDROID_HOME="$(cd "$candidate" && pwd)"
      export ANDROID_HOME
      return 0
    fi
  done

  die "Android SDK not found. Set ANDROID_HOME (Platform 37.0 and Build Tools 36.0.0)."
}

discover_sdk_tools() {
  if [ -n "${SDK_TOOLS:-}" ] && [ -x "$SDK_TOOLS/apksigner" ]; then
    export SDK_TOOLS
    return 0
  fi
  if [ -x "$ANDROID_HOME/build-tools/36.0.0/apksigner" ]; then
    SDK_TOOLS="$ANDROID_HOME/build-tools/36.0.0"
    export SDK_TOOLS
    return 0
  fi
  if [ -d "$ANDROID_HOME/build-tools" ]; then
    local candidate=""
    while IFS= read -r candidate; do
      if [ -x "$candidate/apksigner" ]; then
        SDK_TOOLS="$candidate"
        export SDK_TOOLS
        return 0
      fi
    done < <(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | (sort -rV 2>/dev/null || sort -r))
  fi

  die "Android Build Tools (apksigner) not found under $ANDROID_HOME/build-tools. Set SDK_TOOLS."
}

discover_android_ndk() {
  if [ -n "${ANDROID_NDK_ROOT:-}" ] && [ -d "$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt" ]; then
    export ANDROID_NDK_ROOT
    return 0
  fi
  if [ -n "${ANDROID_NDK_HOME:-}" ] && [ -d "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt" ]; then
    ANDROID_NDK_ROOT="$ANDROID_NDK_HOME"
    export ANDROID_NDK_ROOT
    return 0
  fi

  local candidate=""
  if [ -d "$ANDROID_HOME/android-ndk-r28c/toolchains/llvm/prebuilt" ]; then
    ANDROID_NDK_ROOT="$ANDROID_HOME/android-ndk-r28c"
    export ANDROID_NDK_ROOT
    return 0
  fi

  if [ -d "$ANDROID_HOME/ndk" ]; then
    while IFS= read -r candidate; do
      if [ -d "$candidate/toolchains/llvm/prebuilt" ]; then
        ANDROID_NDK_ROOT="$candidate"
        export ANDROID_NDK_ROOT
        return 0
      fi
    done < <(find "$ANDROID_HOME/ndk" -mindepth 1 -maxdepth 1 -type d | (sort -rV 2>/dev/null || sort -r))
  fi

  shopt -s nullglob
  for candidate in "$ANDROID_HOME"/android-ndk-* "$REPO_ROOT"/../android-ndk-*; do
    if [ -d "$candidate/toolchains/llvm/prebuilt" ]; then
      ANDROID_NDK_ROOT="$(cd "$candidate" && pwd)"
      export ANDROID_NDK_ROOT
      shopt -u nullglob
      return 0
    fi
  done
  shopt -u nullglob

  die "Android NDK r28c not found. Install NDK r28c or set ANDROID_NDK_ROOT (or pass --skip-native)."
}

discover_gradle() {
  if [ -n "${GRADLE:-}" ] && [ -x "$GRADLE" ]; then
    export GRADLE
    return 0
  fi

  shopt -s nullglob
  local candidate=""
  for candidate in \
    "$HOME/.gradle/wrapper/dists/gradle-9.3.1-bin"/*/gradle-9.3.1/bin/gradle \
    "$HOME/.gradle/wrapper/dists/gradle-9."*/*/gradle-9.*/bin/gradle; do
    if [ -x "$candidate" ]; then
      GRADLE="$candidate"
      export GRADLE
      shopt -u nullglob
      return 0
    fi
  done
  shopt -u nullglob

  if command -v gradle >/dev/null 2>&1; then
    GRADLE="$(command -v gradle)"
    export GRADLE
    return 0
  fi

  die "Gradle 9.3.1 not found. Install Gradle 9.3.1 or set GRADLE."
}

discover_adb() {
  if [ -n "${ANDROID_HOME:-}" ] && [ -x "$ANDROID_HOME/platform-tools/adb" ]; then
    printf '%s\n' "$ANDROID_HOME/platform-tools/adb"
    return 0
  fi
  if command -v adb >/dev/null 2>&1; then
    command -v adb
    return 0
  fi
  die "adb not found. Install Android SDK platform-tools or add adb to PATH."
}

read_signing_prop() {
  local file="$1"
  local key="$2"
  awk -F'=' -v k="$key" '
    /^[[:space:]]*#/ || /^[[:space:]]*$/ { next }
    {
      lhs = $1
      gsub(/^[[:space:]]+|[[:space:]]+$/, "", lhs)
      if (lhs == k) {
        val = substr($0, index($0, "=") + 1)
        gsub(/^[[:space:]]+|[[:space:]]+$/, "", val)
        print val
        exit
      }
    }
  ' "$file"
}

load_signing_properties_fallback() {
  local props_file=""
  local candidate=""
  for candidate in "$REPO_ROOT/mobile/signing.properties" "$REPO_ROOT/signing.properties"; do
    if [ -f "$candidate" ]; then
      props_file="$candidate"
      break
    fi
  done
  if [ -z "$props_file" ]; then
    return 0
  fi

  local props_dir
  props_dir="$(cd "$(dirname "$props_file")" && pwd)"

  if [ -z "$KEYSTORE_PATH" ]; then
    local p_ks=""
    p_ks="$(read_signing_prop "$props_file" "storeFile")"
    [ -z "$p_ks" ] && p_ks="$(read_signing_prop "$props_file" "APK_KEYSTORE")"
    if [ -n "$p_ks" ]; then
      case "$p_ks" in
        /*) KEYSTORE_PATH="$p_ks" ;;
        *) KEYSTORE_PATH="$props_dir/$p_ks" ;;
      esac
    fi
  fi

  if [ -z "$KEY_ALIAS" ]; then
    local p_alias=""
    p_alias="$(read_signing_prop "$props_file" "keyAlias")"
    [ -z "$p_alias" ] && p_alias="$(read_signing_prop "$props_file" "APK_ALIAS")"
    [ -n "$p_alias" ] && KEY_ALIAS="$p_alias"
  fi

  if [ -z "$RESOLVED_PASS" ]; then
    local p_pass=""
    p_pass="$(read_signing_prop "$props_file" "storePassword")"
    [ -z "$p_pass" ] && p_pass="$(read_signing_prop "$props_file" "APK_PASS")"
    [ -n "$p_pass" ] && RESOLVED_PASS="$p_pass"
  fi

  if [ -z "$RESOLVED_KEY_PASS" ]; then
    local p_kpass=""
    p_kpass="$(read_signing_prop "$props_file" "keyPassword")"
    [ -z "$p_kpass" ] && p_kpass="$(read_signing_prop "$props_file" "APK_KEY_PASS")"
    [ -n "$p_kpass" ] && RESOLVED_KEY_PASS="$p_kpass"
  fi
}

prompt_password() {
  local mode="$1" # "new" or "existing"
  if [ ! -t 0 ]; then
    die "Keystore password not provided. Set --pass-env <VAR> or export APK_PASS."
  fi

  local pw1="" pw2=""
  if [ "$mode" = "new" ]; then
    while true; do
      read -r -s -p "Enter new keystore password (min 6 chars): " pw1
      echo "" >&2
      if [ "${#pw1}" -lt 6 ]; then
        echo "Password must be at least 6 characters." >&2
        continue
      fi
      read -r -s -p "Confirm new keystore password: " pw2
      echo "" >&2
      if [ "$pw1" != "$pw2" ]; then
        echo "Passwords did not match. Please try again." >&2
        continue
      fi
      break
    done
  else
    read -r -s -p "Enter keystore password for $KEYSTORE_PATH: " pw1
    echo "" >&2
    [ -n "$pw1" ] || die "Keystore password cannot be empty."
  fi
  RESOLVED_PASS="$pw1"
}

detect_keystore_alias() {
  local ks="$1"
  local aliases=""
  aliases="$(
    LC_ALL=C LANG=C APK_PASS="$RESOLVED_PASS" "$JAVA_HOME/bin/keytool" \
      -list -keystore "$ks" -storepass:env APK_PASS 2>/dev/null \
    | awk -F',' '/PrivateKeyEntry/ { gsub(/^[[:space:]]+|[[:space:]]+$/, "", $1); print $1 }'
  )"
  local count
  count="$(printf '%s\n' "$aliases" | sed '/^$/d' | wc -l | tr -d ' ')"
  if [ "$count" -eq 1 ]; then
    printf '%s\n' "$aliases" | sed '/^$/d'
    return 0
  fi
  return 1
}

get_keystore_sha256() {
  local ks="$1"
  local alias_name="$2"
  local out=""
  out="$(
    LC_ALL=C LANG=C APK_PASS="$RESOLVED_PASS" "$JAVA_HOME/bin/keytool" \
      -list -v -keystore "$ks" -alias "$alias_name" -storepass:env APK_PASS 2>/dev/null || true
  )"
  local colon_fp=""
  colon_fp="$(printf '%s\n' "$out" | awk '/SHA256:/ { print $2; exit }')"
  if [ -z "$colon_fp" ]; then
    return 1
  fi
  printf '%s\n' "$colon_fp"
}

print_fingerprint_block() {
  local ks="$1"
  local alias_name="$2"
  local colon_fp=""
  colon_fp="$(get_keystore_sha256 "$ks" "$alias_name" || true)"
  if [ -z "$colon_fp" ]; then
    warn "Could not read SHA-256 fingerprint for alias '$alias_name' in $ks"
    return 1
  fi
  local hex_fp
  hex_fp="$(printf '%s' "$colon_fp" | tr -d ':' | tr '[:upper:]' '[:lower:]')"
  echo ""
  echo "Keystore Certificate Fingerprint:"
  echo "  Keystore : $ks"
  echo "  Alias    : $alias_name"
  echo "  SHA-256  : $colon_fp"
  echo "  Hex (64) : $hex_fp"
  echo ""
}

ensure_kora_checkout() {
  if [ -d "$REPO_ROOT/kora/crates/lib" ]; then
    info "Using existing patched kora checkout at $REPO_ROOT/kora"
    return 0
  fi

  if [ -d "$REPO_ROOT/../kora/crates/lib" ]; then
    info "Linking existing patched kora checkout from $REPO_ROOT/../kora"
    ln -sfn "../kora" "$REPO_ROOT/kora"
    return 0
  fi

  info "Fetching and patching solana-foundation/kora at $KORA_COMMIT..."
  [ -f "$REPO_ROOT/android-kora.patch" ] || die "Missing $REPO_ROOT/android-kora.patch"
  mkdir -p "$REPO_ROOT/kora"
  git init "$REPO_ROOT/kora"
  git -C "$REPO_ROOT/kora" fetch --depth=1 https://github.com/solana-foundation/kora.git "$KORA_COMMIT"
  git -C "$REPO_ROOT/kora" checkout --detach FETCH_HEAD
  git -C "$REPO_ROOT/kora" apply "$REPO_ROOT/android-kora.patch"
}

if [[ $# -eq 1 && "$1" == "--prepare-kora" ]]; then
  ensure_kora_checkout
  exit 0
fi

# Parse CLI flags
INIT_KEYSTORE=""
KEYSTORE_PATH="${APK_KEYSTORE:-}"
KEY_ALIAS="${APK_ALIAS:-}"
PASS_ENV_VAR=""
KEY_PASS_ENV_VAR=""
CERT_DNAME=""
COMMUNITY_MODE=0
PACKAGE_ID=""
RPC_URL=""
OFFICIAL_SIGNER=""
VERSION_CODE=""
VERSION_NAME=""
OUTPUT_APK=""
SKIP_NATIVE=0
DO_INSTALL=0
FORCE_BUILD=0
HAS_BUILD_FLAGS=0

while [ $# -gt 0 ]; do
  case "$1" in
    --init-keystore)
      [ $# -ge 2 ] || die "--init-keystore requires a file path"
      INIT_KEYSTORE="$(resolve_user_path "$2")"
      shift 2
      ;;
    --keystore)
      [ $# -ge 2 ] || die "--keystore requires a file path"
      KEYSTORE_PATH="$(resolve_user_path "$2")"
      HAS_BUILD_FLAGS=1
      shift 2
      ;;
    --alias)
      [ $# -ge 2 ] || die "--alias requires a key alias name"
      KEY_ALIAS="$2"
      shift 2
      ;;
    --pass-env)
      [ $# -ge 2 ] || die "--pass-env requires an environment variable name"
      validate_env_name "$2"
      PASS_ENV_VAR="$2"
      shift 2
      ;;
    --key-pass-env)
      [ $# -ge 2 ] || die "--key-pass-env requires an environment variable name"
      validate_env_name "$2"
      KEY_PASS_ENV_VAR="$2"
      shift 2
      ;;
    --dname)
      [ $# -ge 2 ] || die "--dname requires a distinguished name string"
      CERT_DNAME="$2"
      shift 2
      ;;
    --community)
      COMMUNITY_MODE=1
      shift
      ;;
    --package-id)
      [ $# -ge 2 ] || die "--package-id requires an Android package ID"
      PACKAGE_ID="$2"
      HAS_BUILD_FLAGS=1
      shift 2
      ;;
    --rpc)
      [ $# -ge 2 ] || die "--rpc requires an https:// URL"
      RPC_URL="$2"
      HAS_BUILD_FLAGS=1
      shift 2
      ;;
    --official-signer)
      [ $# -ge 2 ] || die "--official-signer requires a 64-char SHA-256 hex digest"
      OFFICIAL_SIGNER="$2"
      HAS_BUILD_FLAGS=1
      shift 2
      ;;
    --version-code)
      [ $# -ge 2 ] || die "--version-code requires a positive integer"
      VERSION_CODE="$2"
      HAS_BUILD_FLAGS=1
      shift 2
      ;;
    --version-name)
      [ $# -ge 2 ] || die "--version-name requires a version string"
      VERSION_NAME="$2"
      HAS_BUILD_FLAGS=1
      shift 2
      ;;
    --output)
      [ $# -ge 2 ] || die "--output requires a file path"
      OUTPUT_APK="$(resolve_user_path "$2")"
      HAS_BUILD_FLAGS=1
      shift 2
      ;;
    --skip-native)
      SKIP_NATIVE=1
      HAS_BUILD_FLAGS=1
      shift
      ;;
    --install)
      DO_INSTALL=1
      HAS_BUILD_FLAGS=1
      shift
      ;;
    --build)
      FORCE_BUILD=1
      HAS_BUILD_FLAGS=1
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      die "Unknown option: $1 (run with --help for usage)"
      ;;
  esac
done

# Resolve passwords without exposing secrets in process arguments or logs
RESOLVED_PASS=""
if [ -n "$PASS_ENV_VAR" ]; then
  RESOLVED_PASS="${!PASS_ENV_VAR:-}"
  [ -n "$RESOLVED_PASS" ] || die "Environment variable '$PASS_ENV_VAR' is unset or empty."
elif [ -n "${APK_PASS:-}" ]; then
  RESOLVED_PASS="$APK_PASS"
fi

RESOLVED_KEY_PASS=""
if [ -n "$KEY_PASS_ENV_VAR" ]; then
  RESOLVED_KEY_PASS="${!KEY_PASS_ENV_VAR:-}"
  [ -n "$RESOLVED_KEY_PASS" ] || die "Environment variable '$KEY_PASS_ENV_VAR' is unset or empty."
elif [ -n "${APK_KEY_PASS:-}" ]; then
  RESOLVED_KEY_PASS="$APK_KEY_PASS"
fi

# Always discover JDK 17 first (needed by keytool, Gradle, and apksigner)
discover_java_home
export PATH="$JAVA_HOME/bin:$PATH"

# Handle --init-keystore
if [ -n "$INIT_KEYSTORE" ]; then
  if [ -e "$INIT_KEYSTORE" ]; then
    die "Keystore already exists at $INIT_KEYSTORE. Refusing to overwrite; pass --keystore $INIT_KEYSTORE to sign with it."
  fi

  if [ -z "$KEY_ALIAS" ]; then
    if [ "$COMMUNITY_MODE" -eq 1 ]; then
      KEY_ALIAS="npn-community"
    else
      KEY_ALIAS="npn-release"
    fi
  fi

  if [ -z "$CERT_DNAME" ]; then
    if [ "$COMMUNITY_MODE" -eq 1 ]; then
      CERT_DNAME="CN=NPN Kora Community, O=Community, C=US"
    else
      CERT_DNAME="CN=NPN Kora Seeker, O=Neiro Payment Network, C=US"
    fi
  fi

  if [ -z "$RESOLVED_PASS" ]; then
    prompt_password "new"
  elif [ "${#RESOLVED_PASS}" -lt 6 ]; then
    die "Keystore password must be at least 6 characters."
  fi

  mkdir -p "$(dirname "$INIT_KEYSTORE")"
  info "Generating PKCS12 RSA-3072 keystore at $INIT_KEYSTORE (alias: $KEY_ALIAS)..."
  (
    umask 077
    APK_PASS="$RESOLVED_PASS" "$JAVA_HOME/bin/keytool" \
      -genkeypair \
      -keystore "$INIT_KEYSTORE" \
      -storetype PKCS12 \
      -alias "$KEY_ALIAS" \
      -keyalg RSA \
      -keysize 3072 \
      -validity 9125 \
      -dname "$CERT_DNAME" \
      -storepass:env APK_PASS \
      -noprompt
  )
  chmod 600 "$INIT_KEYSTORE"
  print_fingerprint_block "$INIT_KEYSTORE" "$KEY_ALIAS"

  KEYSTORE_PATH="$INIT_KEYSTORE"

  # If user only asked to initialize the keystore, exit cleanly with next-step instructions
  if [ "$HAS_BUILD_FLAGS" -eq 0 ] && [ "$FORCE_BUILD" -eq 0 ]; then
    echo "Keystore created successfully (permissions 600). Keep this file private and backed up."
    echo "Next step — build & sign a community APK:"
    echo "  scripts/build-apk.sh --keystore \"$INIT_KEYSTORE\" --alias \"$KEY_ALIAS\" --community --rpc https://YOUR-MAINNET-RPC --install"
    exit 0
  fi
fi

# Fallback to signing.properties if keystore/pass wasn't provided on CLI/env
load_signing_properties_fallback

# Normalize relative keystore path from APK_KEYSTORE env if needed
if [ -n "$KEYSTORE_PATH" ] && [ ! -f "$KEYSTORE_PATH" ]; then
  candidate_ks="$(resolve_user_path "$KEYSTORE_PATH")"
  if [ -f "$candidate_ks" ]; then
    KEYSTORE_PATH="$candidate_ks"
  fi
fi

if [ -z "$KEYSTORE_PATH" ]; then
  die "No signing keystore configured. Run 'scripts/build-apk.sh --init-keystore ~/npn-community.p12 --community' first, or pass --keystore <path>."
fi
[ -f "$KEYSTORE_PATH" ] || die "Signing keystore not found: $KEYSTORE_PATH"

if [ -z "$RESOLVED_PASS" ]; then
  prompt_password "existing"
fi

# Auto-detect alias if keystore has a single PrivateKeyEntry
if [ -z "$KEY_ALIAS" ]; then
  if detected_alias="$(detect_keystore_alias "$KEYSTORE_PATH")"; then
    KEY_ALIAS="$detected_alias"
    info "Auto-detected keystore alias: $KEY_ALIAS"
  else
    KEY_ALIAS="neiro-device-test"
  fi
fi

# Validate package ID
if [ -z "$PACKAGE_ID" ]; then
  if [ "$COMMUNITY_MODE" -eq 1 ]; then
    PACKAGE_ID="$COMMUNITY_PACKAGE_ID"
  else
    PACKAGE_ID="$OFFICIAL_PACKAGE_ID"
  fi
fi
if [[ ! "$PACKAGE_ID" =~ ^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$ ]]; then
  die "Invalid --package-id: '$PACKAGE_ID'"
fi

# Validate RPC URL if provided
if [ -n "$RPC_URL" ]; then
  if [[ "$RPC_URL" != https://* ]] || [[ "$RPC_URL" =~ [[:space:]\"\\] ]]; then
    die "Invalid --rpc URL (must be a valid https:// URL without spaces or quotes): '$RPC_URL'"
  fi
fi

# Normalize & validate --official-signer if provided
if [ -n "$OFFICIAL_SIGNER" ]; then
  OFFICIAL_SIGNER="$(printf '%s' "$OFFICIAL_SIGNER" | tr -d ':' | tr '[:upper:]' '[:lower:]')"
  if [[ ! "$OFFICIAL_SIGNER" =~ ^[0-9a-f]{64}$ ]]; then
    die "Invalid --official-signer digest: must be 64 hex characters."
  fi
fi

# Validate version overrides if provided
if [ -n "$VERSION_CODE" ] && [[ ! "$VERSION_CODE" =~ ^[1-9][0-9]*$ ]]; then
  die "Invalid --version-code (must be positive integer): '$VERSION_CODE'"
fi

# Inspect signing cert fingerprint before building so we can emit clear safety warnings
KEYSTORE_COLON_FP="$(get_keystore_sha256 "$KEYSTORE_PATH" "$KEY_ALIAS" || true)"
if [ -z "$KEYSTORE_COLON_FP" ]; then
  die "Failed to open keystore '$KEYSTORE_PATH' with alias '$KEY_ALIAS'. Check password and --alias."
fi
KEYSTORE_HEX_FP="$(printf '%s' "$KEYSTORE_COLON_FP" | tr -d ':' | tr '[:upper:]' '[:lower:]')"

if [ "$PACKAGE_ID" = "$OFFICIAL_PACKAGE_ID" ]; then
  if [ -z "$OFFICIAL_SIGNER" ] || [ "$OFFICIAL_SIGNER" != "$KEYSTORE_HEX_FP" ]; then
    echo "" >&2
    warn "Building with official package ID '$OFFICIAL_PACKAGE_ID' using a third-party/unpinned signing key ($KEYSTORE_HEX_FP)."
    echo "  - Installing over an official release will fail with INSTALL_FAILED_UPDATE_INCOMPATIBLE." >&2
    echo "  - Under default gateway mode (ALLOW_COMMUNITY_BUILDS=false), the free Managed RPC" >&2
    echo "    ($DEFAULT_MANAGED_RPC) requires the official signing key via Hardware Key Attestation" >&2
    echo "    and rejects third-party keys (HTTP 403). Even if ALLOW_COMMUNITY_BUILDS=true is enabled," >&2
    echo "    third-party keys are placed in the rate-limited community tier (never official tier)." >&2
    echo "  - For community builds, pass: --community --rpc https://<your-mainnet-rpc>" >&2
    echo "" >&2
  fi
elif [ "$COMMUNITY_MODE" -eq 1 ] && [ -z "$RPC_URL" ]; then
  warn "Building community APK without --rpc. Managed RPC ($DEFAULT_MANAGED_RPC) requires either ALLOW_COMMUNITY_BUILDS=true on the gateway (locked Seeker hardware, feePayer==payer, community quota) or your own HTTPS Solana mainnet RPC in Settings / --rpc."
fi

# Auto-discover Android SDK, Build Tools, and Gradle
discover_android_home
discover_sdk_tools
discover_gradle

info "Toolchain:"
echo "  JAVA_HOME        : $JAVA_HOME"
echo "  ANDROID_HOME     : $ANDROID_HOME"
echo "  SDK_TOOLS        : $SDK_TOOLS"
echo "  GRADLE           : $GRADLE"
echo "  Package ID       : $PACKAGE_ID"
echo "  Default RPC      : ${RPC_URL:-$DEFAULT_MANAGED_RPC}"
echo "  Signer SHA-256   : $KEYSTORE_HEX_FP"

# Build or verify native Rust library
NATIVE_SO="$REPO_ROOT/mobile/native/target/aarch64-linux-android/release/libneiro_seeker.so"
STAGED_SO="$REPO_ROOT/mobile/build/native-libs/arm64-v8a/libneiro_seeker.so"

if [ "$SKIP_NATIVE" -eq 1 ]; then
  if [ -f "$NATIVE_SO" ]; then
    info "Skipping native Rust build (--skip-native); reusing $NATIVE_SO"
  elif [ -f "$STAGED_SO" ]; then
    info "Skipping native Rust build (--skip-native); reusing $STAGED_SO"
  else
    die "--skip-native specified, but no prebuilt libneiro_seeker.so found. Run without --skip-native first."
  fi
else
  discover_android_ndk
  echo "  ANDROID_NDK_ROOT : $ANDROID_NDK_ROOT"

  if [ -d "$HOME/.cargo/bin" ]; then
    export PATH="$HOME/.cargo/bin:$PATH"
  fi
  command -v cargo >/dev/null 2>&1 || die "Rust cargo not found. Install rustup stable with target aarch64-linux-android."
  if command -v rustup >/dev/null 2>&1; then
    if ! rustup target list --installed --toolchain stable 2>/dev/null | grep -qx "aarch64-linux-android"; then
      warn "Rust target 'aarch64-linux-android' may not be installed for stable. Run: rustup target add aarch64-linux-android --toolchain stable"
    fi
  fi

  ensure_kora_checkout
  info "Building native Rust engine (libneiro_seeker.so)..."
  "$REPO_ROOT/mobile/build-native.sh"
fi

# Assemble Gradle passthrough properties
GRADLE_ARGS=("-PnpnApplicationId=$PACKAGE_ID")
if [ -n "$RPC_URL" ]; then
  GRADLE_ARGS+=("-PnpnDefaultRpc=$RPC_URL")
fi
if [ -n "$OFFICIAL_SIGNER" ]; then
  GRADLE_ARGS+=("-PnpnOfficialSignerSha256=$OFFICIAL_SIGNER")
fi
if [ -n "$VERSION_CODE" ]; then
  GRADLE_ARGS+=("-PnpnVersionCode=$VERSION_CODE")
fi
if [ -n "$VERSION_NAME" ]; then
  GRADLE_ARGS+=("-PnpnVersionName=$VERSION_NAME")
fi

APK_OUT_PATH="${OUTPUT_APK:-$REPO_ROOT/mobile/build/NPN-Kora-Seeker.apk}"

info "Building and signing APK -> $APK_OUT_PATH"
APK_KEYSTORE="$KEYSTORE_PATH" \
APK_ALIAS="$KEY_ALIAS" \
APK_PASS="$RESOLVED_PASS" \
APK_KEY_PASS="$RESOLVED_KEY_PASS" \
APK_OUT="$APK_OUT_PATH" \
  "$REPO_ROOT/mobile/package.sh" "${GRADLE_ARGS[@]}"

info "Verifying APK signature..."
VERIFY_OUTPUT="$("$SDK_TOOLS/apksigner" verify --verbose --print-certs "$APK_OUT_PATH")"
VERIFIED_SHA256="$(printf '%s\n' "$VERIFY_OUTPUT" | awk -F'SHA-256 digest: ' '/Signer #1 certificate SHA-256 digest:/ { print $2; exit }')"

echo ""
echo "================================================================"
echo "Build & Signature Verification SUCCEEDED"
echo "  APK Path       : $APK_OUT_PATH"
echo "  Package ID     : $PACKAGE_ID"
echo "  Default RPC    : ${RPC_URL:-$DEFAULT_MANAGED_RPC}"
echo "  Cert SHA-256   : ${VERIFIED_SHA256:-$KEYSTORE_HEX_FP}"
echo "================================================================"

if [ "$DO_INSTALL" -eq 1 ]; then
  ADB_BIN="$(discover_adb)"
  info "Installing APK via adb ($ADB_BIN)..."
  device_count="$("$ADB_BIN" devices | awk 'NR>1 && $2=="device" { count++ } END { print count+0 }')"
  if [ "$device_count" -eq 0 ]; then
    die "No authorized Android device connected. Enable USB debugging on your Seeker and check '$ADB_BIN devices'."
  fi
  "$ADB_BIN" install -r "$APK_OUT_PATH"
  installed_path="$("$ADB_BIN" shell pm path "$PACKAGE_ID" 2>/dev/null | tr -d '\r' || true)"
  if [ -n "$installed_path" ]; then
    echo "Installed and verified on device:"
    echo "  Package : $PACKAGE_ID"
    echo "  Device  : $installed_path"
  else
    warn "adb install returned 0, but could not confirm package path via pm path $PACKAGE_ID"
  fi
fi
