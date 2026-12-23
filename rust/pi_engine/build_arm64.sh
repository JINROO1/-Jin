#!/usr/bin/env bash
set -euo pipefail

# Compila libpi_engine.so para Android 15 (API 35+) en ARM64 y x86_64
# con alineación ELF de 16KB y compatibilidad SELinux W^X.
#
# Requisitos:
#   - rustup + targets aarch64-linux-android y x86_64-linux-android
#   - ANDROID_NDK_HOME o ANDROID_SDK_ROOT/ndk/<version> (NDK r27+)

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
OUT_DIR="${REPO_ROOT}/app/src/main/jniLibs"
API_LEVEL="${ANDROID_API_LEVEL:-35}"

export PATH="${HOME}/.cargo/bin:${PATH}"

if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
  if [[ -n "${ANDROID_SDK_ROOT:-}" && -d "${ANDROID_SDK_ROOT}/ndk" ]]; then
    ANDROID_NDK_HOME="$(find "${ANDROID_SDK_ROOT}/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)"
  elif [[ -n "${ANDROID_HOME:-}" && -d "${ANDROID_HOME}/ndk" ]]; then
    ANDROID_NDK_HOME="$(find "${ANDROID_HOME}/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)"
  fi
fi

if [[ -z "${ANDROID_NDK_HOME:-}" || ! -d "${ANDROID_NDK_HOME}" ]]; then
  echo "ERROR: No se encontró Android NDK. Define ANDROID_NDK_HOME o ANDROID_SDK_ROOT." >&2
  exit 1
fi

HOST_OS="$(uname -s | tr '[:upper:]' '[:lower:]')"
HOST_ARCH="$(uname -m)"
if [[ "${HOST_OS}" == "darwin" ]]; then
  PREBUILT_TAG="darwin-x86_64"
else
  PREBUILT_TAG="linux-x86_64"
fi

TOOLCHAIN_BIN="${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/${PREBUILT_TAG}/bin"
if [[ ! -d "${TOOLCHAIN_BIN}" ]]; then
  echo "ERROR: No existe toolchain LLVM en ${TOOLCHAIN_BIN} (${HOST_OS}/${HOST_ARCH})" >&2
  exit 1
fi

if [[ ! -x "${TOOLCHAIN_BIN}/aarch64-linux-android${API_LEVEL}-clang" ]]; then
  RESOLVED_API="$(ls -1 "${TOOLCHAIN_BIN}"/aarch64-linux-android*-clang 2>/dev/null \
    | sed -E 's|.*aarch64-linux-android([0-9]+)-clang$|\1|' \
    | sort -n \
    | awk -v max="${API_LEVEL}" '$1 <= max { best = $1 } END { if (best != "") print best }')"
  if [[ -z "${RESOLVED_API}" ]]; then
    echo "ERROR: No se encontró aarch64-linux-android*-clang compatible en ${TOOLCHAIN_BIN}" >&2
    exit 1
  fi
  echo "==> AVISO: NDK no incluye API ${API_LEVEL}; usando API ${RESOLVED_API} disponible."
  API_LEVEL="${RESOLVED_API}"
fi

if [[ ! -x "${TOOLCHAIN_BIN}/x86_64-linux-android${API_LEVEL}-clang" ]]; then
  echo "ERROR: No existe ${TOOLCHAIN_BIN}/x86_64-linux-android${API_LEVEL}-clang" >&2
  exit 1
fi

export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="${TOOLCHAIN_BIN}/aarch64-linux-android${API_LEVEL}-clang"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_AR="${TOOLCHAIN_BIN}/llvm-ar"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-z,common-page-size=16384 -C target-feature=+neon"

export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="${TOOLCHAIN_BIN}/x86_64-linux-android${API_LEVEL}-clang"
export CARGO_TARGET_X86_64_LINUX_ANDROID_AR="${TOOLCHAIN_BIN}/llvm-ar"
export CARGO_TARGET_X86_64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-z,common-page-size=16384"

READELF="${TOOLCHAIN_BIN}/llvm-readelf"
NM="${TOOLCHAIN_BIN}/llvm-nm"
STRIP="${TOOLCHAIN_BIN}/llvm-strip"

mkdir -p "${OUT_DIR}/arm64-v8a" "${OUT_DIR}/x86_64"

echo "==> Usando NDK: ${ANDROID_NDK_HOME} (API ${API_LEVEL})"
echo "==> Compilando aarch64-linux-android (arm64-v8a)..."
cargo build --manifest-path "${SCRIPT_DIR}/Cargo.toml" --release --target aarch64-linux-android

echo "==> Compilando x86_64-linux-android (x86_64)..."
cargo build --manifest-path "${SCRIPT_DIR}/Cargo.toml" --release --target x86_64-linux-android

cp -f "${SCRIPT_DIR}/target/aarch64-linux-android/release/libpi_engine.so" "${OUT_DIR}/arm64-v8a/libpi_engine.so"
cp -f "${SCRIPT_DIR}/target/x86_64-linux-android/release/libpi_engine.so" "${OUT_DIR}/x86_64/libpi_engine.so"

# Garantiza que los binarios queden stripped y limpios
"${STRIP}" --strip-unneeded "${OUT_DIR}/arm64-v8a/libpi_engine.so"
"${STRIP}" --strip-unneeded "${OUT_DIR}/x86_64/libpi_engine.so"

verify_so() {
  local so_path="$1"
  echo "--- Verificando ${so_path} ---"
  ls -lh "${so_path}"
  "${READELF}" -lW "${so_path}" | grep -E "LOAD|Align"
  local bad_align
  bad_align="$("${READELF}" -lW "${so_path}" | awk '/LOAD/{print $NF}' | grep -vE '^(0x4000|0x10000|0x40000)$' || true)"
  if [[ -n "${bad_align}" ]]; then
    echo "ERROR: Segmento LOAD sin alineación >= 16KB en ${so_path}: ${bad_align}" >&2
    exit 1
  fi
  "${NM}" -D --defined-only "${so_path}" | grep "Java_com_example_engine_PiNativeBridge_"
}

verify_so "${OUT_DIR}/arm64-v8a/libpi_engine.so"
verify_so "${OUT_DIR}/x86_64/libpi_engine.so"

echo "OK: libpi_engine.so compilado y verificado (16KB ELF + símbolos JNI) para arm64-v8a y x86_64."
