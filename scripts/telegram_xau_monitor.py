import json
import math
import os
import sys
import urllib.parse
import urllib.request
from datetime import datetime, timezone
from zoneinfo import ZoneInfo

UA = "GoldNoteXAU-Monitor/1.0"
WIB = ZoneInfo("Asia/Jakarta")
NEW_YORK = ZoneInfo("America/New_York")


def fetch_json(url: str, timeout: int = 12):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def fetch_live_quote():
    try:
        data = fetch_json(
            "https://forex-data-feed.swissquote.com/public-quotes/bboquotes/instrument/XAU/USD"
        )
        if data and isinstance(data, list):
            prices = data[0].get("spreadProfilePrices", [])
            if prices:
                p = prices[0]
                bid = float(p["bid"])
                ask = float(p["ask"])
                if 100 < bid <= ask < 100000:
                    return {
                        "source": "Swissquote",
                        "bid": bid,
                        "ask": ask,
                        "mid": (bid + ask) / 2.0,
                        "spread": ask - bid,
                    }
    except Exception:
        pass

    try:
        data = fetch_json("https://api.gold-api.com/price/XAU")
        price = float(data["price"])
        if 100 < price < 100000:
            return {
                "source": "Gold-API",
                "bid": price,
                "ask": price,
                "mid": price,
                "spread": 0.45,
            }
    except Exception:
        pass

    return None


def fetch_candles(interval: str, range_str: str, binance_interval: str):
    interval_seconds = {"15m": 15 * 60, "1h": 60 * 60}.get(interval)
    if interval_seconds is None:
        raise ValueError(f"Unsupported candle interval: {interval}")
    now_seconds = int(datetime.now(timezone.utc).timestamp())
    hosts = ("query1.finance.yahoo.com", "query2.finance.yahoo.com")
    for host in hosts:
        try:
            url = f"https://{host}/v8/finance/chart/GC%3DF?interval={interval}&range={range_str}"
            data = fetch_json(url)
            res = data["chart"]["result"][0]
            q = res["indicators"]["quote"][0]
            out = []
            for i, timestamp in enumerate(res["timestamp"]):
                o, h, l, c = q["open"][i], q["high"][i], q["low"][i], q["close"][i]
                if (
                    timestamp + interval_seconds <= now_seconds
                    and None not in (o, h, l, c)
                    and c > 100
                ):
                    out.append((float(o), float(h), float(l), float(c)))
            if len(out) >= 30:
                return out, "Yahoo GC=F"
        except Exception:
            pass

    try:
        url = f"https://api.binance.com/api/v3/klines?symbol=PAXGUSDT&interval={binance_interval}&limit=180"
        data = fetch_json(url)
        now_ms = now_seconds * 1000
        out = [
            (float(k[1]), float(k[2]), float(k[3]), float(k[4]))
            for k in data
            if int(k[6]) <= now_ms
        ]
        if len(out) >= 30:
            return out, "Binance PAXG"
    except Exception:
        pass

    return [], "NONE"


def ema(values, period: int):
    if len(values) < period:
        return values[-1] if values else 0.0
    k = 2.0 / (period + 1)
    e = sum(values[:period]) / period
    for v in values[period:]:
        e = v * k + e * (1.0 - k)
    return e


def rsi(values, period: int = 14):
    if len(values) <= period:
        return 50.0
    gains, losses = [], []
    for i in range(1, len(values)):
        d = values[i] - values[i - 1]
        gains.append(max(d, 0.0))
        losses.append(max(-d, 0.0))
    avg_g = sum(gains[-period:]) / period
    avg_l = sum(losses[-period:]) / period
    if avg_l == 0:
        return 100.0
    rs = avg_g / avg_l
    return 100.0 - (100.0 / (1.0 + rs))


def atr(candles, period: int = 14):
    if len(candles) <= period:
        return 4.0
    trs = []
    for i in range(1, len(candles)):
        _, h, l, _ = candles[i]
        pc = candles[i - 1][3]
        trs.append(max(h - l, abs(h - pc), abs(l - pc)))
    return sum(trs[-period:]) / period


def detect_sweep(candles):
    if len(candles) < 21:
        return None
    last = candles[-1]
    prior = candles[-21:-1]
    p_high = max(c[1] for c in prior)
    p_low = min(c[2] for c in prior)
    o, h, l, c = last
    body = max(abs(c - o), 0.05)
    up_wick = h - max(o, c)
    dn_wick = min(o, c) - l
    if h >= p_high and c < p_high and up_wick >= body * 1.8:
        return "SWEEP ATAS"
    if l <= p_low and c > p_low and dn_wick >= body * 1.8:
        return "SWEEP BAWAH"
    return None


def send_telegram(token: str, chat_id: str, text: str):
    url = f"https://api.telegram.org/bot{token}/sendMessage"
    payload = urllib.parse.urlencode(
        {"chat_id": chat_id, "text": text, "disable_web_page_preview": "true"}
    ).encode("utf-8")
    req = urllib.request.Request(url, data=payload, method="POST")
    with urllib.request.urlopen(req, timeout=15) as resp:
        return resp.status


def main():
    mode = os.getenv("MONITOR_MODE", "signal").strip().lower()
    token = os.getenv("TELEGRAM_BOT_TOKEN", "").strip()
    chat_id = os.getenv("TELEGRAM_CHAT_ID", "").strip()
    now_utc = datetime.now(timezone.utc)
    now_wib = now_utc.astimezone(WIB)
    now_ny = now_utc.astimezone(NEW_YORK)

    quote = fetch_live_quote()
    m15, m15_src = fetch_candles("15m", "10d", "15m")
    h1, h1_src = fetch_candles("1h", "1mo", "1h")

    if not quote or not h1 or not m15:
        print(f"Feed tidak lengkap (quote={bool(quote)}, m15={len(m15)}, h1={len(h1)}).")
        return 0
    if m15_src != h1_src:
        print(f"Feed OHLCV campuran diblokir (M15={m15_src}, H1={h1_src}).")
        return 0

    h1_closes = [c[3] for c in h1]
    m15_closes = [c[3] for c in m15]
    ema20 = ema(h1_closes, 20)
    ema50 = ema(h1_closes, 50)
    rsi14 = rsi(m15_closes, 14)
    atr14 = atr(m15, 14)
    sweep = detect_sweep(m15)

    ny_minutes = now_ny.hour * 60 + now_ny.minute
    is_golden = (2 * 60 <= ny_minutes <= 5 * 60) or (7 * 60 + 30 <= ny_minutes <= 11 * 60)
    sesi = "JAM EMAS" if is_golden else "WASPADA"

    if mode == "weekly":
        week = h1[-120:] if len(h1) >= 120 else h1
        w_open = week[0][0]
        w_close = week[-1][3]
        w_high = max(c[1] for c in week)
        w_low = min(c[2] for c in week)
        change = w_close - w_open
        rng = w_high - w_low
        trend = "BULLISH" if ema20 > ema50 else "BEARISH"
        msg = (
            f"RAPOR MINGGUAN XAUUSD\n"
            f"Waktu: {now_wib.strftime('%d/%m/%Y %H:%M')} WIB\n\n"
            f"Open: ${w_open:.2f} | Close: ${w_close:.2f} ({change:+.2f})\n"
            f"High: ${w_high:.2f} | Low: ${w_low:.2f} (Range ${rng:.2f})\n"
            f"Tren H1: {trend} | ATR14 M15: ${atr14:.2f}\n"
            f"Feed: {quote['source']} / {h1_src}\n"
            f"Catatan: Evaluasi jurnal minggu ini, hindari jam sepi & spread lebar."
        )
        should_send = True
    else:
        bias = "BULLISH" if ema20 > ema50 else "BEARISH"
        signal = "HOLD"
        if bias == "BULLISH" and 48 <= rsi14 <= 68:
            signal = "BUY"
        elif bias == "BEARISH" and 32 <= rsi14 <= 52:
            signal = "SELL"

        spread_ok = quote["spread"] <= max(atr14 * 0.18, 0.45)
        if signal == "HOLD" or not spread_ok:
            grade = "SKIP"
        elif is_golden and sweep is None and (
            (signal == "BUY" and rsi14 >= 54) or (signal == "SELL" and rsi14 <= 46)
        ):
            grade = "A+"
        elif sweep is None:
            grade = "A"
        else:
            grade = "B"

        entry = quote["mid"]
        sl_dist = max(atr14 * 1.5, 2.5)
        if signal == "BUY":
            sl = entry - sl_dist
            tp1 = entry + sl_dist * 1.5
            tp2 = entry + sl_dist * 2.5
        elif signal == "SELL":
            sl = entry + sl_dist
            tp1 = entry - sl_dist * 1.5
            tp2 = entry - sl_dist * 2.5
        else:
            sl = tp1 = tp2 = 0.0

        plan = (
            f"Entry: ${entry:.2f} | SL: ${sl:.2f}\n"
            f"TP1: ${tp1:.2f} | TP2: ${tp2:.2f}\n"
            if signal != "HOLD"
            else "Belum ada setup kuat.\n"
        )
        sweep_txt = f"\n⚠ {sweep} terdeteksi di M15" if sweep else ""
        msg = (
            f"GoldNote XAU · {signal} (GRADE {grade})\n"
            f"Sesi: {sesi} · {now_wib.strftime('%H:%M')} WIB\n"
            f"Harga: ${entry:.2f} (Spread ${quote['spread']:.2f} · {quote['source']})\n"
            f"H1: {bias} | RSI14 M15: {rsi14:.1f} | ATR14: ${atr14:.2f}\n"
            f"{plan}{sweep_txt}"
        )
        should_send = (
            mode == "manual"
            or grade in ("A+", "A")
            or (is_golden and sweep is not None)
        )

    print(msg)
    if not should_send:
        print("Skip kirim Telegram (bukan A+/A atau sweep Jam Emas).")
        return 0
    if not token or not chat_id:
        print("TELEGRAM_BOT_TOKEN / TELEGRAM_CHAT_ID belum diisi di GitHub Secrets.")
        return 0

    status = send_telegram(token, chat_id, msg)
    print(f"Telegram terkirim (HTTP {status}).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
