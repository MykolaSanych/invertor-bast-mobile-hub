"""Генератор нейронних голосових фраз для сповіщень HomeHub.

Бере всі рядкові літерали між маркерами VOICE-BEGIN / VOICE-END у
composeapp/.../service/VoicePhrases.kt і для кожного голосу записує
composeapp/src/main/assets/voice/<голос>/<sha1[:12]>.mp3 (ім'я - SHA-1 тексту,
так само рахує VoiceAnnouncer). Зайві старі файли прибирає.

Потрібен інтернет (edge-tts, служба Microsoft) лише під час генерації;
у застосунку записи працюють офлайн.

    pip install edge-tts miniaudio lameenc numpy
    python tools/gen_voice.py

Після синтезу кожен новий запис робиться гучним (loudify): компресія динаміки
+ нормалізація до RMS ≈ −13 дБ з обмежувачем піків −0,5 дБ - сирий edge-tts
звучить тихо (≈ −22 дБ), на телефоні фраза губилась. Оброблені файли
позначаються в .loud (щоб повторний запуск не підсилював двічі).
"""
import asyncio
import hashlib
import pathlib
import re
import sys

import edge_tts
import lameenc
import miniaudio
import numpy as np

ROOT = pathlib.Path(__file__).resolve().parents[1]
SRC = ROOT / "composeapp/src/main/java/com/chapay/homehub/compose/service/VoicePhrases.kt"
OUT = ROOT / "composeapp/src/main/assets/voice"

# Поліна - як у голосовій навігації дрона (pitch +22Hz, rate +6%).
VOICES = {
    "polina": dict(voice="uk-UA-PolinaNeural", pitch="+22Hz", rate="+6%"),
    "ostap": dict(voice="uk-UA-OstapNeural", pitch="+0Hz", rate="+4%"),
}


def phrases() -> list[str]:
    text = SRC.read_text(encoding="utf-8")
    block = text.split("// VOICE-BEGIN", 1)[1].split("// VOICE-END", 1)[0]
    found = re.findall(r'"((?:[^"\\]|\\.)*)"', block)
    # Ключі мап (grid, AUTO, ...) - не фрази: фраза завжди закінчується знаком.
    out = [p for p in found if p and p[-1] in ".!?"]
    return list(dict.fromkeys(out))


TARGET_RMS_DB = -13.0
PEAK_DB = -0.5


def loudify(path: pathlib.Path) -> None:
    """Компресія + нормалізація + м'який обмежувач; перезаписує MP3 (mono 24 кГц, 64 кбіт/с)."""
    d = miniaudio.decode_file(str(path), output_format=miniaudio.SampleFormat.FLOAT32, nchannels=1)
    sr = d.sample_rate
    x = np.asarray(d.samples, dtype=np.float32)
    if x.size == 0:
        return
    # 1) компресор 3:1 вище −24 дБ (огинаюча ~10 мс атака / 120 мс відпуск)
    env = np.empty_like(x)
    a_att, a_rel = np.exp(-1.0 / (0.010 * sr)), np.exp(-1.0 / (0.120 * sr))
    e = 0.0
    ax = np.abs(x)
    for i in range(x.size):
        v = ax[i]
        e = a_att * e + (1 - a_att) * v if v > e else a_rel * e + (1 - a_rel) * v
        env[i] = e
    thr = 10 ** (-24 / 20)
    gain = np.where(env > thr, (thr / np.maximum(env, 1e-9)) ** (1 - 1 / 3.0), 1.0)
    y = x * gain
    # 2) нормалізація за RMS мовних ділянок (тиша не рахується)
    voiced = np.abs(y) > 10 ** (-45 / 20)
    rms = np.sqrt(np.mean(y[voiced] ** 2)) if voiced.any() else 1e-3
    y *= 10 ** (TARGET_RMS_DB / 20) / max(rms, 1e-6)
    # 3) обмежувач піків: миттєва атака, відпуск 60 мс
    lim = 10 ** (PEAK_DB / 20)
    g = 1.0
    rel = np.exp(-1.0 / (0.060 * sr))
    out = np.empty_like(y)
    for i in range(y.size):
        need = lim / abs(y[i]) if abs(y[i]) > lim else 1.0
        g = need if need < g else rel * g + (1 - rel) * 1.0
        g = min(g, need)
        out[i] = y[i] * g
    pcm = (np.clip(out, -1, 1) * 32767).astype("<i2").tobytes()
    enc = lameenc.Encoder()
    enc.set_bit_rate(64)
    enc.set_in_sample_rate(sr)
    enc.set_channels(1)
    enc.set_quality(2)
    path.write_bytes(enc.encode(pcm) + enc.flush())


def name_of(text: str) -> str:
    return hashlib.sha1(text.encode("utf-8")).hexdigest()[:12] + ".mp3"


async def main() -> None:
    items = phrases()
    print(f"фраз: {len(items)}")
    for key, opts in VOICES.items():
        d = OUT / key
        d.mkdir(parents=True, exist_ok=True)
        want = {name_of(p): p for p in items}
        for f in d.glob("*.mp3"):
            if f.name not in want:
                f.unlink()
                print("  прибрано", f.name)
        for fname, p in want.items():
            dst = d / fname
            if dst.exists() and dst.stat().st_size > 0:
                continue
            for attempt in range(3):
                try:
                    await edge_tts.Communicate(p, **opts).save(str(dst))
                    break
                except Exception as e:  # мережа/служба - повторюємо
                    print(f"  повтор {attempt + 1}: {e}", file=sys.stderr)
                    await asyncio.sleep(2)
            else:
                raise SystemExit(f"не вдалося: {key} {p}")
            print(f"  {key} {fname}  {p}")
        # Гучність: обробляємо ще не оброблені (список у .loud).
        mark = d / ".loud"
        done = set(mark.read_text().split()) if mark.exists() else set()
        todo = [f for f in sorted(want) if f not in done]
        for fname in todo:
            loudify(d / fname)
        mark.write_text("\n".join(sorted(set(want) & (done | set(todo)))))
        if todo:
            print(f"  {key}: підсилено {len(todo)}")
    total = sum(f.stat().st_size for f in OUT.rglob("*.mp3"))
    print(f"готово, {total // 1024} КБ")


if __name__ == "__main__":
    asyncio.run(main())
