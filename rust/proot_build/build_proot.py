#!/usr/bin/env python3
"""
Compila libproot.so y libproot_loader.so reales desde las fuentes oficiales de
termux/proot y Samba talloc para Android 15 (API 35+), ARM64 y x86_64.

- Enlaza libtalloc de forma estática (cero dependencias de Termux ni libtalloc.so externa).
- Usa PROOT_UNBUNDLE_LOADER para ejecutar libproot_loader.so desde nativeLibraryDir
  cumpliendo SELinux W^X en Android 10–15.
- Alinea todos los segmentos LOAD a 16KB (0x4000) con -Wl,-z,max-page-size=16384.
"""

import os
import platform
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import urllib.request
from pathlib import Path

TALLOC_VERSION = "2.4.3"
TALLOC_URL = f"https://www.samba.org/ftp/talloc/talloc-{TALLOC_VERSION}.tar.gz"
PROOT_URL = "https://github.com/termux/proot/archive/refs/heads/master.tar.gz"

PROOT_SOURCES = [
    "cli/cli.c",
    "cli/proot.c",
    "cli/note.c",
    "execve/enter.c",
    "execve/exit.c",
    "execve/shebang.c",
    "execve/elf.c",
    "execve/ldso.c",
    "execve/auxv.c",
    "execve/aoxp.c",
    "path/binding.c",
    "path/glue.c",
    "path/canon.c",
    "path/f2fs-bug.c",
    "path/path.c",
    "path/proc.c",
    "path/temp.c",
    "syscall/seccomp.c",
    "syscall/syscall.c",
    "syscall/chain.c",
    "syscall/enter.c",
    "syscall/exit.c",
    "syscall/early_exit.c",
    "syscall/sysnum.c",
    "syscall/socket.c",
    "syscall/heap.c",
    "syscall/rlimit.c",
    "syscall/pipe_shadow.c",
    "syscall/netlink_fds.c",
    "tracee/tracee.c",
    "tracee/mem.c",
    "tracee/reg.c",
    "tracee/event.c",
    "tracee/seccomp.c",
    "tracee/statx.c",
    "ptrace/ptrace.c",
    "ptrace/user.c",
    "ptrace/wait.c",
    "extension/extension.c",
    "extension/ashmem_memfd/ashmem_memfd.c",
    "extension/kompat/kompat.c",
    "extension/fake_id0/chown.c",
    "extension/fake_id0/getsockopt.c",
    "extension/fake_id0/sendmsg.c",
    "extension/fake_id0/socket.c",
    "extension/fake_id0/open.c",
    "extension/fake_id0/unlink.c",
    "extension/fake_id0/rename.c",
    "extension/fake_id0/chmod.c",
    "extension/fake_id0/utimensat.c",
    "extension/fake_id0/access.c",
    "extension/fake_id0/exec.c",
    "extension/fake_id0/link.c",
    "extension/fake_id0/symlink.c",
    "extension/fake_id0/mk.c",
    "extension/fake_id0/stat.c",
    "extension/fake_id0/helper_functions.c",
    "extension/fake_id0/fake_id0.c",
    "extension/hidden_files/hidden_files.c",
    "extension/mountinfo/mountinfo.c",
    "extension/port_switch/port_switch.c",
    "extension/sysvipc/sysvipc.c",
    "extension/sysvipc/sysvipc_msg.c",
    "extension/sysvipc/sysvipc_sem.c",
    "extension/sysvipc/sysvipc_shm.c",
    "extension/link2symlink/link2symlink.c",
    "extension/fix_symlink_size/fix_symlink_size.c",
]

TARGETS = [
    {
        "abi": "arm64-v8a",
        "clang_prefix": "aarch64-linux-android",
        "loader_addr": "0x5400000000",
        "has_pokedata_workaround": True,
    },
    {
        "abi": "x86_64",
        "clang_prefix": "x86_64-linux-android",
        "loader_addr": "0x600000000000",
        "has_pokedata_workaround": False,
    },
]


def find_ndk() -> Path:
    ndk = os.environ.get("ANDROID_NDK_HOME", "").strip()
    if ndk and Path(ndk).is_dir():
        return Path(ndk)
    for root_var in ("ANDROID_SDK_ROOT", "ANDROID_HOME"):
        sdk = os.environ.get(root_var, "").strip()
        if sdk and (Path(sdk) / "ndk").is_dir():
            candidates = sorted((Path(sdk) / "ndk").iterdir())
            if candidates:
                return candidates[-1]
    raise RuntimeError("No se encontró Android NDK. Define ANDROID_NDK_HOME o ANDROID_SDK_ROOT.")


def prebuilt_tag() -> str:
    return "darwin-x86_64" if platform.system().lower() == "darwin" else "linux-x86_64"


def run(cmd: list[str], cwd: Path | None = None) -> str:
    res = subprocess.run(cmd, cwd=cwd, text=True, capture_output=True)
    if res.returncode != 0:
        sys.stderr.write(f"CMD FAILED ({res.returncode}): {' '.join(cmd)}\n")
        if res.stdout:
            sys.stderr.write(res.stdout + "\n")
        if res.stderr:
            sys.stderr.write(res.stderr + "\n")
        raise RuntimeError(f"Command failed: {cmd[0]}")
    return res.stdout


def download_and_extract(url: str, dest: Path) -> None:
    dest.mkdir(parents=True, exist_ok=True)
    archive = dest.parent / (dest.name + ".tar.gz")
    print(f"==> Descargando {url}")
    urllib.request.urlretrieve(url, archive)
    with tarfile.open(archive, "r:gz") as tf:
        members = tf.getmembers()
        for m in members:
            parts = Path(m.name).parts
            if len(parts) <= 1:
                continue
            m.name = str(Path(*parts[1:]))
            tf.extract(m, dest)
    archive.unlink(missing_ok=True)


def write_talloc_config(inc_dir: Path) -> None:
    # Header mínimo y exacto compatible con Android bionic (API 35) para talloc 2.4.3.
    (inc_dir / "config.h").write_text(
        """#ifndef PI_TALLOC_CONFIG_H
#define PI_TALLOC_CONFIG_H
#define _GNU_SOURCE 1
#define TALLOC_BUILD_VERSION_MAJOR 2
#define TALLOC_BUILD_VERSION_MINOR 4
#define TALLOC_BUILD_VERSION_RELEASE 3
#define HAVE_STDINT_H 1
#define HAVE_STDBOOL_H 1
#define HAVE_STDLIB_H 1
#define HAVE_STDARG_H 1
#define HAVE_STRING_H 1
#define HAVE_STRINGS_H 1
#define HAVE_SYS_TYPES_H 1
#define HAVE_SYS_STAT_H 1
#define HAVE_UNISTD_H 1
#define HAVE_ERRNO_H 1
#define HAVE_FCNTL_H 1
#define HAVE_LIMITS_H 1
#define HAVE_SYS_AUXV_H 1
#define HAVE_GETAUXVAL 1
#define HAVE_MMAP 1
#define HAVE_STRNLEN 1
#define HAVE_STRDUP 1
#define HAVE_STRNDUP 1
#define HAVE_ASPRINTF 1
#define HAVE_VASPRINTF 1
#define HAVE_MEMSET 1
#define HAVE_MEMMOVE 1
#define HAVE_MEMCPY 1
#define HAVE_VSNPRINTF 1
#define HAVE_SNPRINTF 1
#define HAVE_CONSTRUCTOR_ATTRIBUTE 1
#define HAVE_DESTRUCTOR_ATTRIBUTE 1
#define HAVE_VA_COPY 1
#define HAVE_VISIBILITY_ATTR 1
#define HAVE_TYPEOF 1
#define HAVE_STRERROR_R 1
#define HAVE_POSIX_MEMALIGN 1
#define HAVE_STRLCPY 1
#define HAVE_STRLCAT 1
#define HAVE_INTPTR_T 1
#define HAVE_UINTPTR_T 1
#define HAVE_BOOL 1
#define HAVE_LONGLONG 1
#define SIZEOF_SIZE_T 8
#define SIZEOF_VOID_P 8
#define SIZEOF_LONG 8
#define SIZEOF_INT 4
#define SIZEOF_SHORT 2
#define __STDC_WANT_LIB_EXT1__ 1
#define HAVE_BZERO 1
#endif
""",
        encoding="utf-8",
    )
    # Minimal replace.h wrapper so talloc.c builds cleanly against Android bionic libc.
    (inc_dir / "replace.h").write_text(
        """#ifndef PI_TALLOC_REPLACE_H
#define PI_TALLOC_REPLACE_H
#include "config.h"
#include <errno.h>
#include <limits.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>
#ifndef MIN
#define MIN(a,b) ((a)<(b)?(a):(b))
#endif
#ifndef MAX
#define MAX(a,b) ((a)>(b)?(a):(b))
#endif
#ifndef _PUBLIC_
#define _PUBLIC_ __attribute__((visibility("default")))
#endif
#ifndef _PRIVATE_
#define _PRIVATE_ __attribute__((visibility("hidden")))
#endif
#ifndef PRINTF_ATTRIBUTE
#define PRINTF_ATTRIBUTE(a,b) __attribute__((format(printf,a,b)))
#endif
#ifndef UNUSED_ATTRIBUTE
#define UNUSED_ATTRIBUTE __attribute__((unused))
#endif
#ifndef discard_const_p
#define discard_const_p(type, ptr) ((type *)(uintptr_t)(const void *)(ptr))
#endif
#ifndef unlikely
#define unlikely(cond) __builtin_expect(!!(cond), 0)
#endif
#ifndef likely
#define likely(cond) __builtin_expect(!!(cond), 1)
#endif
#ifndef _DEPRECATED_
#define _DEPRECATED_ __attribute__((deprecated))
#endif
#ifndef ZERO_STRUCT
#define ZERO_STRUCT(x) memset((char *)&(x), 0, sizeof(x))
#endif
#ifndef ZERO_STRUCTP
#define ZERO_STRUCTP(x) do { if ((x) != NULL) memset((char *)(x), 0, sizeof(*(x))); } while(0)
#endif
#endif
""",
        encoding="utf-8",
    )


def verify_16kb(readelf: Path, binary: Path, require_16kb: bool = True) -> None:
    out = run([str(readelf), "-lW", str(binary)])
    aligns = []
    for line in out.splitlines():
        if line.strip().startswith("LOAD"):
            aligns.append(line.strip().split()[-1])
    if not aligns:
        raise RuntimeError(f"No se encontraron segmentos LOAD en {binary}")
    if require_16kb:
        bad = [a for a in aligns if int(a, 16) < 0x4000]
        if bad:
            raise RuntimeError(f"Alineación < 16KB en {binary}: {aligns}")
    print(f"    OK {binary.name}: {binary.stat().st_size // 1024} KB · LOAD align={','.join(aligns)}")


def build_target(
    target: dict,
    toolchain_bin: Path,
    api_level: int,
    proot_src: Path,
    talloc_src: Path,
    work_dir: Path,
    out_root: Path,
) -> None:
    abi = target["abi"]
    cc = toolchain_bin / f"{target['clang_prefix']}{api_level}-clang"
    ar = toolchain_bin / "llvm-ar"
    strip = toolchain_bin / "llvm-strip"
    readelf = toolchain_bin / "llvm-readelf"
    nm = toolchain_bin / "llvm-nm"

    tdir = work_dir / abi
    if tdir.exists():
        shutil.rmtree(tdir)
    tdir.mkdir(parents=True)

    print(f"\n==> [{abi}] Compilando libtalloc.a ({TALLOC_VERSION})...")
    talloc_inc = tdir / "talloc_inc"
    talloc_inc.mkdir()
    write_talloc_config(talloc_inc)
    talloc_obj = tdir / "talloc.o"
    talloc_lib = tdir / "libtalloc.a"
    run(
        [
            str(cc),
            "-O2",
            "-fPIE",
            "-fvisibility=hidden",
            f"-I{talloc_inc}",
            f"-I{talloc_src}",
            "-c",
            str(talloc_src / "talloc.c"),
            "-o",
            str(talloc_obj),
        ]
    )
    run([str(ar), "rcs", str(talloc_lib), str(talloc_obj)])

    print(f"==> [{abi}] Compilando libproot_loader.so...")
    loader_dir = tdir / "loader"
    loader_dir.mkdir()
    loader_cflags = [
        "-O2",
        "-fPIC",
        "-ffreestanding",
        "-fno-stack-protector",
        "-fno-asynchronous-unwind-tables",
        "-D_FILE_OFFSET_BITS=64",
        "-D_GNU_SOURCE",
        f"-I{tdir}",
        f"-I{proot_src}",
    ]
    loader_c_obj = loader_dir / "loader.o"
    loader_s_obj = loader_dir / "assembly.o"
    run([str(cc), *loader_cflags, "-c", str(proot_src / "loader/loader.c"), "-o", str(loader_c_obj)])
    run([str(cc), *loader_cflags, "-c", str(proot_src / "loader/assembly.S"), "-o", str(loader_s_obj)])

    loader_out = tdir / "libproot_loader.so"
    loader_ldflags = [
        "-static",
        "-nostdlib",
        "-Wl,--build-id=none",
        f"-Wl,-Ttext={target['loader_addr']}",
        "-Wl,--rosegment",
        "-Wl,-z,noexecstack",
        "-Wl,-z,max-page-size=16384",
        "-Wl,-z,common-page-size=16384",
    ]
    run([str(cc), str(loader_c_obj), str(loader_s_obj), *loader_ldflags, "-o", str(loader_out)])

    # Generar build.h con soporte process_vm + seccomp_filter (Android API 35+)
    (tdir / "build.h").write_text(
        """#ifndef BUILD_H
#define BUILD_H
#define VERSION "5.4.0-termux-pi"
#define HAVE_PROCESS_VM
#define HAVE_SECCOMP_FILTER
#endif
""",
        encoding="utf-8",
    )

    extra_objs: list[Path] = []
    if target["has_pokedata_workaround"]:
        syms = run([str(nm), str(loader_out)])
        m_poke = re.search(r"([0-9a-fA-F]+)\s+\S\s+pokedata_workaround\b", syms)
        m_start = re.search(r"([0-9a-fA-F]+)\s+\S\s+_start\b", syms)
        if not m_poke or not m_start:
            raise RuntimeError(f"No se hallaron símbolos pokedata_workaround/_start en {loader_out}")
        offset = int(m_poke.group(1), 16) - int(m_start.group(1), 16)
        info_c = loader_dir / "loader-info.c"
        info_c.write_text(
            f"#include <unistd.h>\nconst ssize_t offset_to_pokedata_workaround={offset};\n",
            encoding="utf-8",
        )
        info_obj = loader_dir / "loader-info.o"
        run([str(cc), "-O2", "-fPIE", "-c", str(info_c), "-o", str(info_obj)])
        extra_objs.append(info_obj)

    run([str(strip), "--strip-unneeded", str(loader_out)])

    print(f"==> [{abi}] Compilando libproot.so ({len(PROOT_SOURCES)} unidades)...")
    proot_objs: list[Path] = []
    proot_cflags = [
        "-O2",
        "-fPIE",
        "-D_FILE_OFFSET_BITS=64",
        "-D_GNU_SOURCE",
        '-DPROOT_UNBUNDLE_LOADER="/system/bin"',
        "-Wno-unused-parameter",
        "-Wno-sign-compare",
        "-Wno-deprecated-declarations",
        "-Wno-missing-field-initializers",
        "-include",
        "string.h",
        f"-I{tdir}",
        f"-I{proot_src}",
        f"-I{talloc_src}",
    ]
    for rel in PROOT_SOURCES:
        src_file = proot_src / rel
        if not src_file.exists():
            continue
        obj_file = tdir / "obj" / Path(rel).with_suffix(".o")
        obj_file.parent.mkdir(parents=True, exist_ok=True)
        run([str(cc), *proot_cflags, "-c", str(src_file), "-o", str(obj_file)])
        proot_objs.append(obj_file)

    proot_out = tdir / "libproot.so"
    proot_ldflags = [
        "-pie",
        "-fPIE",
        "-Wl,-z,noexecstack",
        "-Wl,-z,max-page-size=16384",
        "-Wl,-z,common-page-size=16384",
    ]
    run(
        [
            str(cc),
            *[str(o) for o in proot_objs],
            *[str(o) for o in extra_objs],
            str(talloc_lib),
            *proot_ldflags,
            "-o",
            str(proot_out),
        ]
    )
    run([str(strip), "--strip-unneeded", str(proot_out)])

    dest_dir = out_root / abi
    dest_dir.mkdir(parents=True, exist_ok=True)
    shutil.copy2(proot_out, dest_dir / "libproot.so")
    shutil.copy2(loader_out, dest_dir / "libproot_loader.so")

    verify_16kb(readelf, dest_dir / "libproot.so", require_16kb=True)
    verify_16kb(readelf, dest_dir / "libproot_loader.so", require_16kb=True)


def main() -> None:
    repo_root = Path(__file__).resolve().parents[2]
    out_root = repo_root / "app" / "src" / "main" / "jniLibs"
    api_level = int(os.environ.get("ANDROID_API_LEVEL", "35"))
    ndk = find_ndk()
    toolchain_bin = ndk / "toolchains" / "llvm" / "prebuilt" / prebuilt_tag() / "bin"
    if not toolchain_bin.is_dir():
        raise RuntimeError(f"No existe toolchain LLVM en {toolchain_bin}")

    if not (toolchain_bin / f"aarch64-linux-android{api_level}-clang").is_file():
        available = []
        for entry in toolchain_bin.glob("aarch64-linux-android*-clang"):
            m = re.fullmatch(r"aarch64-linux-android(\d+)-clang", entry.name)
            if m:
                available.append(int(m.group(1)))
        candidates = sorted(a for a in available if a <= api_level)
        if not candidates:
            raise RuntimeError(f"No se encontró clang Android compatible en {toolchain_bin} para API <= {api_level}")
        resolved = candidates[-1]
        print(f"==> AVISO: NDK no incluye API {api_level}; usando API {resolved} disponible.")
        api_level = resolved

    print(f"==> NDK: {ndk} (API {api_level})")

    with tempfile.TemporaryDirectory(prefix="pi_proot_build_") as tmp:
        work = Path(tmp)
        proot_repo = work / "proot"
        talloc_repo = work / "talloc"
        download_and_extract(PROOT_URL, proot_repo)
        download_and_extract(TALLOC_URL, talloc_repo)
        proot_src = proot_repo / "src"

        for target in TARGETS:
            build_target(target, toolchain_bin, api_level, proot_src, talloc_repo, work / "build", out_root)

    print("\nOK: libproot.so y libproot_loader.so compilados y verificados (16KB ELF) para arm64-v8a y x86_64.")


if __name__ == "__main__":
    main()
