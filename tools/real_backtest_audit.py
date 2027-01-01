#!/usr/bin/env python3
"""Download closed GC=F bars from Yahoo Finance for the Kotlin audit test."""

import argparse
import csv
import json
import math
import time
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import quote
from urllib.request import Request, urlopen


INTERVALS = (
    ("M15", "15m", "60d", 15 * 60_000),
    ("H1", "1h", "730d", 60 * 60_000),
)


def utc_text(timestamp_ms):
    return datetime.fromtimestamp(timestamp_ms / 1000, timezone.utc).isoformat()


def fetch_chart(interval, requested_range):
    symbol = quote("GC=F", safe="")
    url = (
        f"https://query1.finance.yahoo.com/v8/finance/chart/{symbol}"
        f"?range={requested_range}&interval={interval}&events=history"
    )
    request = Request(
        url,
        headers={
            "User-Agent": "Mozilla/5.0 (compatible; K13-RealBacktestAudit/1.0)",
            "Accept": "application/json",
        },
    )
    last_error = None
    for attempt in range(3):
        try:
            with urlopen(request, timeout=45) as response:
                payload = json.load(response)
            result = payload.get("chart", {}).get("result")
            error = payload.get("chart", {}).get("error")
            if error or not result:
                raise RuntimeError(f"Yahoo Finance chart response: {error or 'no result'}")
            return result[0]
        except (HTTPError, URLError, TimeoutError, json.JSONDecodeError, RuntimeError) as exc:
            last_error = exc
            if attempt < 2:
                time.sleep(2**attempt)
    raise RuntimeError(f"Could not fetch GC=F {interval} data: {last_error}") from last_error


def extract_bars(chart, bar_ms, now_ms):
    timestamps = chart.get("timestamp") or []
    indicators = chart.get("indicators", {}).get("quote") or []
    if not indicators:
        raise RuntimeError("Yahoo Finance response has no OHLC quote data.")
    quote_data = indicators[0]
    bars_by_timestamp = {}
    for index, timestamp in enumerate(timestamps):
        timestamp_ms = int(timestamp) * 1000
        if timestamp_ms + bar_ms > now_ms:
            continue
        values = []
        for name in ("open", "high", "low", "close"):
            series = quote_data.get(name) or []
            values.append(series[index] if index < len(series) else None)
        volume_series = quote_data.get("volume") or []
        volume = volume_series[index] if index < len(volume_series) else None
        if any(value is None for value in values):
            continue
        open_price, high, low, close = (float(value) for value in values)
        if not all(math.isfinite(value) and value > 0 for value in values):
            continue
        if high < max(open_price, close) or low > min(open_price, close) or high < low:
            continue
        volume_value = float(volume) if volume is not None else 0.0
        if not math.isfinite(volume_value) or volume_value < 0:
            volume_value = 0.0
        bars_by_timestamp[timestamp_ms] = (
            timestamp_ms,
            open_price,
            high,
            low,
            close,
            volume_value,
        )
    return [bars_by_timestamp[key] for key in sorted(bars_by_timestamp)]


def describe_bars(name, interval, requested_range, bar_ms, bars):
    gaps = [
        (bars[index][0] - bars[index - 1][0]) // bar_ms
        for index in range(1, len(bars))
        if bars[index][0] - bars[index - 1][0] > bar_ms
    ]
    return {
        "symbol": "GC=F",
        "source": "Yahoo Finance chart API",
        "timeframe": name,
        "interval": interval,
        "requested_range": requested_range,
        "bar_duration_ms": bar_ms,
        "bars": len(bars),
        "first_bar_open_utc": utc_text(bars[0][0]) if bars else None,
        "last_bar_open_utc": utc_text(bars[-1][0]) if bars else None,
        "last_bar_close_utc": utc_text(bars[-1][0] + bar_ms) if bars else None,
        "timestamp_gap_count": len(gaps),
        "unobserved_intervals_between_bars": sum(gap - 1 for gap in gaps),
        "largest_timestamp_gap_hours": round(max(gaps, default=1) * bar_ms / 3_600_000, 2),
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output-dir", type=Path, required=True)
    args = parser.parse_args()
    args.output_dir.mkdir(parents=True, exist_ok=True)
    now_ms = int(datetime.now(timezone.utc).timestamp() * 1000)
    metadata = {
        "fetched_at_utc": datetime.now(timezone.utc).isoformat(),
        "cost_assumptions_usd_per_oz": {
            "full_round_trip_spread": 0.50,
            "slippage": 0.10,
            "round_trip_commission": 0.05,
            "swap": 0.0,
            "note": (
                "Fixed conservative model, not historical Yahoo bid/ask. "
                "GC=F is a futures series, so spot overnight swap is excluded."
            ),
        },
        "datasets": {},
    }
    for name, interval, requested_range, bar_ms in INTERVALS:
        chart = fetch_chart(interval, requested_range)
        bars = extract_bars(chart, bar_ms, now_ms)
        minimum = 500 if name == "M15" else 550
        if len(bars) < minimum:
            raise RuntimeError(
                f"Insufficient closed {name} bars from Yahoo Finance: "
                f"{len(bars)} found, {minimum} required; refusing synthetic fallback."
            )
        with (args.output_dir / f"GC=F_{name}.csv").open(
            "w", newline="", encoding="utf-8"
        ) as output:
            writer = csv.writer(output)
            writer.writerow(("timestamp_ms", "open", "high", "low", "close", "volume"))
            writer.writerows(bars)
        metadata["datasets"][name] = describe_bars(
            name, interval, requested_range, bar_ms, bars
        )
        print(
            f"{name}: {len(bars)} closed real bars, "
            f"{metadata['datasets'][name]['first_bar_open_utc']} to "
            f"{metadata['datasets'][name]['last_bar_close_utc']}; "
            f"{metadata['datasets'][name]['timestamp_gap_count']} timestamp gaps "
            f"({metadata['datasets'][name]['unobserved_intervals_between_bars']} "
            "unobserved intervals, including market closures)."
        )
    (args.output_dir / "data-metadata.json").write_text(
        json.dumps(metadata, indent=2) + "\n", encoding="utf-8"
    )
    properties = {
        "fetched_at_utc": metadata["fetched_at_utc"],
        "spread_usd": metadata["cost_assumptions_usd_per_oz"]["full_round_trip_spread"],
        "slippage_usd": metadata["cost_assumptions_usd_per_oz"]["slippage"],
        "commission_usd": metadata["cost_assumptions_usd_per_oz"]["round_trip_commission"],
        "swap_usd": metadata["cost_assumptions_usd_per_oz"]["swap"],
    }
    for name, dataset in metadata["datasets"].items():
        properties.update({f"{name}.{key}": value for key, value in dataset.items()})
    (args.output_dir / "data-metadata.properties").write_text(
        "".join(f"{key}={value}\n" for key, value in properties.items()),
        encoding="utf-8",
    )


if __name__ == "__main__":
    main()
