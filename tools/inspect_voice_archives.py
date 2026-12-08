#!/usr/bin/env python3
"""Static archive inspection only. Never extracts to disk or executes supplied files."""
from __future__ import annotations

import hashlib
import io
import json
import re
import struct
import zipfile
from collections import Counter
from pathlib import Path

ARCHIVES = [Path("Editor dll.zip"), Path("AI Model.zip"), Path("megpoidV7.zip")]
MAX_NESTED_ARCHIVE_BYTES = 120 * 1024 * 1024
MAX_STRING_OUTPUT = 40


def pe_architecture(data: bytes) -> str:
    if not data.startswith(b"MZ") or len(data) < 0x40:
        return "not PE"
    try:
        pe_offset = struct.unpack_from("<I", data, 0x3C)[0]
        if data[pe_offset:pe_offset + 4] != b"PE\0\0":
            return "MZ header, PE signature not found"
        machine = struct.unpack_from("<H", data, pe_offset + 4)[0]
        return {
            0x014C: "PE x86 (32-bit Windows)",
            0x8664: "PE AMD64 (64-bit Windows)",
            0xAA64: "PE ARM64 Windows",
            0x01C4: "PE ARM Thumb-2 Windows",
        }.get(machine, f"PE machine=0x{machine:04x}")
    except (IndexError, struct.error):
        return "MZ header, invalid PE header"


def pe_static_symbols(data: bytes) -> tuple[list[str], list[str]]:
    """Read PE import DLL names and exported names; never loads or executes the image."""
    if not data.startswith(b"MZ") or len(data) < 0x100:
        return [], []
    try:
        pe = struct.unpack_from("<I", data, 0x3C)[0]
        if data[pe:pe + 4] != b"PE\0\0":
            return [], []
        coff = pe + 4
        section_count = struct.unpack_from("<H", data, coff + 2)[0]
        optional_size = struct.unpack_from("<H", data, coff + 16)[0]
        optional = coff + 20
        magic = struct.unpack_from("<H", data, optional)[0]
        if magic == 0x20B:
            data_dir = optional + 112
        elif magic == 0x10B:
            data_dir = optional + 96
        else:
            return [], []

        sections = []
        section_start = optional + optional_size
        for index in range(section_count):
            offset = section_start + index * 40
            virtual_size, virtual_address, raw_size, raw_pointer = struct.unpack_from("<IIII", data, offset + 8)
            sections.append((virtual_address, max(virtual_size, raw_size), raw_pointer, raw_size))

        def rva_to_offset(rva: int) -> int | None:
            if rva == 0:
                return None
            for virtual_address, span, raw_pointer, raw_size in sections:
                if virtual_address <= rva < virtual_address + span:
                    offset = raw_pointer + (rva - virtual_address)
                    if offset < raw_pointer + raw_size and offset < len(data):
                        return offset
            return None

        def c_string(offset: int | None) -> str:
            if offset is None or offset < 0 or offset >= len(data):
                return ""
            end = data.find(b"\0", offset, min(len(data), offset + 4096))
            if end < 0:
                return ""
            return data[offset:end].decode("ascii", errors="replace")

        exports: list[str] = []
        imports: list[str] = []
        export_rva = struct.unpack_from("<I", data, data_dir)[0]
        if export_rva:
            export_offset = rva_to_offset(export_rva)
            if export_offset is not None and export_offset + 40 <= len(data):
                name_count = struct.unpack_from("<I", data, export_offset + 24)[0]
                names_rva = struct.unpack_from("<I", data, export_offset + 32)[0]
                names_offset = rva_to_offset(names_rva)
                if names_offset is not None:
                    for index in range(min(name_count, 10000)):
                        name_rva = struct.unpack_from("<I", data, names_offset + index * 4)[0]
                        name = c_string(rva_to_offset(name_rva))
                        if name:
                            exports.append(name)

        import_rva = struct.unpack_from("<I", data, data_dir + 8)[0]
        if import_rva:
            import_offset = rva_to_offset(import_rva)
            if import_offset is not None:
                for index in range(1000):
                    descriptor = import_offset + index * 20
                    if descriptor + 20 > len(data):
                        break
                    original_thunk, timestamp, chain, name_rva, first_thunk = struct.unpack_from("<IIIII", data, descriptor)
                    if not any((original_thunk, timestamp, chain, name_rva, first_thunk)):
                        break
                    name = c_string(rva_to_offset(name_rva))
                    if name:
                        imports.append(name)

        return exports, imports
    except (IndexError, struct.error, ValueError):
        return [], []


def describe_magic(data: bytes) -> str:
    if data.startswith(b"MZ"):
        return pe_architecture(data)
    if data.startswith(b"\x7fELF"):
        return "ELF (Linux/Android native binary candidate)"
    if data.startswith(b"PK\x03\x04"):
        return "ZIP archive"
    if data.startswith(b"\x89HDF\r\n\x1a\n"):
        return "HDF5"
    if data.startswith(b"SQLite format 3"):
        return "SQLite database"
    if data.startswith(b"\x00asm"):
        return "WebAssembly"
    return "header=" + data[:20].hex(" ") if data else "empty"


def printable_strings(data: bytes) -> list[str]:
    found = re.findall(rb"[\x20-\x7e]{6,}", data)
    output = []
    for raw in found:
        value = raw.decode("ascii", errors="ignore").strip()
        if value and value not in output:
            output.append(value)
        if len(output) >= MAX_STRING_OUTPUT:
            break
    return output


def decode_s5_model_payload(encoded: bytes) -> bytes:
    """Static Python port of vea_s5_decode_model_payload for model inspection."""
    if len(encoded) < 16:
        return b""
    if encoded[:4] not in {b"VTMB", b"VTBR", b"VTMG", b"VPIT", b"VPNV", b"VHNV"}:
        return encoded

    declared_size = struct.unpack_from("<I", encoded, 4)[0]
    end_offset = declared_size + 8
    if end_offset < 16 or len(encoded) < end_offset:
        end_offset = len(encoded)
    output_size = end_offset - 16
    seed = struct.unpack_from("<I", encoded, 12)[0]
    state_a, state_b, state_c = 0x159A55E5, 0x1F123BB5, 0x05491333
    last_seed_source = seed
    words, tail = divmod(output_size, 4)
    output = bytearray(output_size)
    mask = 0xFFFFFFFF

    for index in range(words):
        last_seed_source = state_a
        previous_c = state_c
        stepped_seed = (((seed << 11) & mask) ^ seed) & mask
        state_c = (
            previous_c
            ^ ((((previous_c >> 11) ^ stepped_seed) >> 8) ^ stepped_seed)
        ) & mask
        cipher_word = struct.unpack_from("<I", encoded, 16 + index * 4)[0]
        decoded_word = (state_c ^ cipher_word) & mask
        struct.pack_into("<I", output, index * 4, decoded_word)
        seed, state_a, state_b = state_a, state_b, previous_c

    if tail:
        tail_offset = 16 + words * 4
        packed_tail = int.from_bytes(encoded[tail_offset:tail_offset + tail], "little")
        tail_state = (((last_seed_source << 11) & mask) ^ last_seed_source) & mask
        mixed = (
            ((((state_c >> 11) ^ tail_state) >> 8)
             ^ tail_state ^ state_c ^ packed_tail)
        ) & mask
        output[words * 4:] = mixed.to_bytes(4, "little")[:tail]
    return bytes(output)


def inspect_pitch_range_member(label: str, entry_name: str, encoded: bytes) -> None:
    """Print only the selected pitch_range subtree from AI_Megpoid.vtb2."""
    suffix = bytes.fromhex("692333652e635a5425356b396a32642c325a72532f2b2f32")
    lookup_key = hashlib.md5(b"pitch_range" + suffix).hexdigest()
    try:
        decoded = decode_s5_model_payload(encoded)
        root = json.loads(decoded.decode("utf-8-sig"))
        mode_selector_key = "0f457de4deea73b586c1096a67f5043d"
        mode_values = {
            "33b7e0362ddc29ee3680fb4ec0cd444e": 1,
            "54b41d56a2014ccfcc0c39ad7c738d62": 2,
            "2f9585e327df5df9eaffdbabc4b52d8b": 3,
        }
        selector_value = root.get(mode_selector_key) if isinstance(root, dict) else None
        selected_mode = mode_values.get(selector_value, 0)
        print(
            f"S5_RENDER_ROOT_MODE archive={label} member={entry_name} "
            f"selector={selector_value!r} mode={selected_mode}"
        )
        selected_context = root.get("5be3f5d6495f68286523e230e2d0d9a4") if isinstance(root, dict) else None
        selected_config = (
            selected_context.get("154c806ba4d274fad9c7484acdc1779e")
            if isinstance(selected_context, dict) else None
        )
        runtime_options = (
            selected_config.get("a4ba655a061e6151f80574e6088492a0")
            if isinstance(selected_config, dict) else None
        )
        option_keys = {
            "render_root_mode_value": "f4e011d914c8e2b43b6001d3b1b25d61",
            "gate_flag_8b9": "cbd2fdc974d29ff082731867aaf987ef",
            "gate_flag_8bb": "c66fd316423b92858a57f3d97e637544",
        }
        print(
            f"S5_SELECTED_RENDER_CONFIG archive={label} "
            f"found={isinstance(selected_config, dict)}"
        )
        print(
            f"S5_RUNTIME_OPTIONS archive={label} "
            f"found={isinstance(runtime_options, dict)}"
        )
        if isinstance(runtime_options, dict):
            for option_name, option_key in option_keys.items():
                option_value = runtime_options.get(option_key, "<missing>")
                print(
                    f"S5_SELECTED_RENDER_OPTION name={option_name} "
                    f"key={option_key} value={option_value!r}"
                )
        value = root.get(lookup_key) if isinstance(root, dict) else None
        print(
            f"S5_PITCH_RANGE_LOOKUP archive={label} member={entry_name} "
            f"key={lookup_key} found={isinstance(value, dict)}"
        )
        if not isinstance(value, dict):
            return

        candidate_names = (
            "version", "reader_version", "format_version", "schema_version",
            "minimum", "maximum", "min", "max", "lower", "upper",
            "min_pitch", "max_pitch", "minimum_pitch", "maximum_pitch",
            "min_f0", "max_f0", "minimum_frequency", "maximum_frequency",
            "min_frequency", "max_frequency", "pitch_min", "pitch_max",
        )
        named_keys = {
            hashlib.md5(name.encode("utf-8") + suffix).hexdigest(): name
            for name in candidate_names
        }
        matches = [
            f"{named_keys[key]}={child!r}"
            for key, child in value.items()
            if key in named_keys
        ]
        print("S5_PITCH_RANGE_FIELDS " + ("; ".join(matches) if matches else "no common field names matched"))
        rendered = json.dumps(value, ensure_ascii=True, separators=(",", ":"))
        print("S5_PITCH_RANGE_JSON " + rendered[:6000])
    except Exception as exc:
        print(
            f"S5_PITCH_RANGE_DECODE_FAILED archive={label} member={entry_name} "
            f"error={type(exc).__name__}: {exc}"
        )


def inspect_zip(zf: zipfile.ZipFile, label: str, depth: int = 0) -> None:
    infos = [item for item in zf.infolist() if not item.is_dir()]
    extensions = Counter(Path(item.filename).suffix.lower() or "[no extension]" for item in infos)

    print(f"\n=== ARCHIVE {label} (depth={depth}) ===")
    print(
        f"files={len(infos)} total_uncompressed={sum(i.file_size for i in infos)} "
        f"total_compressed={sum(i.compress_size for i in infos)}"
    )
    print("EXTENSIONS " + ", ".join(f"{key}:{value}" for key, value in extensions.most_common()))

    for item in infos:
        try:
            data = zf.read(item)
        except Exception as exc:
            print(f"READ_FAILED {item.filename}: {type(exc).__name__}: {exc}")
            continue
        digest = hashlib.sha256(data).hexdigest()
        print(
            f"FILE {len(data):>12} bytes | {item.compress_size:>12} packed | "
            f"{item.filename} | {describe_magic(data[:512])} | sha256={digest}"
        )

        suffix = Path(item.filename).suffix.lower()
        if Path(item.filename).name == "AI_Megpoid.vtb2":
            inspect_pitch_range_member(label, item.filename, data)
        if suffix == ".vmanifest":
            manifest_text = data.decode("utf-8-sig", errors="replace")
            match = re.search(r'(?m)^Version\s*=\s*"([^"]+)"\s*$', manifest_text)
            if match:
                print(
                    f"VDM_MANIFEST_DISPLAY_VERSION {label}!/{item.filename} "
                    f"version_string={match.group(1)!r} "
                    "note=manifest string; not nested numeric JSON Version.Major"
                )
        if suffix == ".json":
            try:
                parsed_json = json.loads(data.decode("utf-8-sig"))
                if isinstance(parsed_json, dict):
                    version = parsed_json.get("Version")
                    if isinstance(version, dict):
                        components = {
                            key: version.get(key)
                            for key in ("Major", "Minor", "Revision")
                        }
                        numeric = all(
                            isinstance(value, int) and not isinstance(value, bool) and value >= 0
                            for value in components.values()
                        )
                        print(
                            f"VDM_VERSION_OBJECT_CANDIDATE {label}!/{item.filename} "
                            f"components={components} all_non_negative_integers={numeric}"
                        )
            except (UnicodeDecodeError, json.JSONDecodeError):
                pass
        if suffix == ".dll":
            exports, imports = pe_static_symbols(data)
            if imports:
                print(f"--- PE IMPORT DLLS {item.filename} ---")
                print(", ".join(imports[:80]))
            if exports:
                print(f"--- PE EXPORTS {item.filename} ---")
                print(", ".join(exports[:160]))
            else:
                print(f"PE_EXPORTS {item.filename}: no named exports decoded")
        if suffix in {".vmanifest", ".json", ".xml", ".txt", ".md", ".ini", ".cfg", ".properties", ".vsstyle"}:
            try:
                decoded = data.decode("utf-8-sig").replace("\\x00", "")
                visible = sum(char.isprintable() or char in "\\r\\n\\t" for char in decoded) / max(1, len(decoded))
                if (visible > 0.70 or suffix == ".vmanifest") and len(decoded) <= 24000:
                    print(f"--- TEXT {label}!/{item.filename} ---")
                    print(decoded)
            except UnicodeDecodeError:
                pass

        if suffix in {".vpit", ".vhnv", ".vtmg", ".vtb2", ".vmanifest"}:
            strings = printable_strings(data)
            if strings:
                print(f"--- ASCII STRINGS {label}!/{item.filename} ---")
                for value in strings[:MAX_STRING_OUTPUT]:
                    print(value[:240])

        name = item.filename.lower()
        if depth < 2 and (
            name.endswith(".zip") or name.endswith(".jar") or name.endswith(".nupkg")
        ) and len(data) <= MAX_NESTED_ARCHIVE_BYTES:
            try:
                with zipfile.ZipFile(io.BytesIO(data)) as nested:
                    inspect_zip(nested, f"{label}!/{item.filename}", depth + 1)
            except Exception as exc:
                print(f"NESTED_ARCHIVE_FAILED {item.filename}: {type(exc).__name__}: {exc}")


def main() -> None:
    for path in ARCHIVES:
        if not path.exists():
            print(f"MISSING {path}")
            continue
        data = path.read_bytes()
        print(f"\n### TOP LEVEL: {path}")
        print(
            f"size={len(data)} sha256={hashlib.sha256(data).hexdigest()} "
            f"magic={describe_magic(data[:512])}"
        )
        try:
            with zipfile.ZipFile(path) as archive:
                bad_member = archive.testzip()
                print(f"ZIP_TEST={'OK' if bad_member is None else 'BAD:' + bad_member}")
                inspect_zip(archive, str(path))
        except Exception as exc:
            print(f"ZIP_OPEN_FAILED {type(exc).__name__}: {exc}")


if __name__ == "__main__":
    main()
