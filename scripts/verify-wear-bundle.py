"""Check an Aria Wear bundle locally before creating a Google Play edit."""
import sys
from zipfile import BadZipFile, ZipFile


# ELF class and e_machine for the two targets in wear/build.gradle.kts.
ABIS = {"arm64-v8a": (2, 183), "armeabi-v7a": (1, 40)}
ENGINE = b"uniffi_aria_mobile_core_fn_constructor_ariamobileengine_new\0"


def check(path):
    with ZipFile(path) as bundle:
        # The manifest in a bundle uses protobuf. Check for the watch feature
        # so a phone bundle with the same package name cannot pass by mistake.
        manifest = "base/manifest/AndroidManifest.xml"
        if manifest not in bundle.namelist() or b"android.hardware.type.watch" not in bundle.read(manifest):
            raise ValueError("expected a Wear OS manifest")
        for abi, (elf_class, machine) in ABIS.items():
            name = f"base/lib/{abi}/libaria_mobile_core.so"
            if bundle.namelist().count(name) != 1:
                raise ValueError(f"expected one copy of {name}")
            data = bundle.read(name)
            # Only accept a little-endian shared library for this ABI. The
            # UniFFI constructor name survives stripping in the dynamic symbols.
            if not (data[:6] == b"\x7fELF" + bytes((elf_class, 1))
                    and data[16:20] == bytes((3, 0, machine, 0))
                    and ENGINE in data):
                raise ValueError(f"invalid calling library for {abi}")


if __name__ == "__main__":
    try:
        check(sys.argv[1])
    except (BadZipFile, OSError, ValueError) as exc:
        sys.exit(f"play-upload: invalid watch bundle ({exc})")
