# Plan: buffering pauses at the start of 4K playback (Opus, 3 Dec 2026)

Opus's plan based on the measurements of 3 Dec (see PLAN.md, "Tests on the stick of 3 Dec"). Written by Sonnet.

## What the logs say
- The reopen at 4.38 GB comes from the jump to the resume position, not from restoring the tracks: every resume of an MKV opens the header (pos 0), the index at the end of the file, the first cluster (9870), and then the resume position.
- A restore that picks the same track reloads nothing (`TrackSelectorResult.isEquivalent`).
- The waste is the pre-loading on short opens: every `open()` immediately requests 3 × 1 MB on the same SMB connection, even when only a few KB are needed.
- Media3 1.9 starts with 1 s of buffer and restarts after a pause with 2 s: too little for 35 Mbps over Wi-Fi. `smb` is not among the "local" schemes of `DefaultLoadControl`.

## Steps
0. (optional) Baseline measurement: resume with and without saved tracks.
1. `PlayerScreen`: `setBufferDurationsMs(50_000, 50_000, 3_000, 6_000)` with the 64 MB cap unchanged (only the builder's generic methods: in 1.9.0 mixing them with the "ForStreaming" ones raises no errors, but the local-playback values stop following the generic ones). If pauses remain: 4_000/8_000; if resume takes more than ~4.5 s: 2_500/5_000.
2. Measure the bytes requested and never delivered (`ReadAhead.unusedBytes()`), in the log as `smb close pos=… unused=…KB ms=…`.
3. Ramp-up on open: blocks of 128 KB, 256 KB, 512 KB one at a time, then 1 MB × 3 (`ReadTuning.initialChunkSize`). Do not increase parallelism on open.
4. (only if `close ms` > 150 stays frequent) close without blocking, letting in-flight reads finish before closing the handle.
5. (only if restoring tracks causes an extra open) preferred languages before `prepare()`.
- Always: `applyTrackChoice` returns whether the selection changes; log `tracks restored … reselect=…`.

## Unit tests
Ramp-up (sizes 1000, 2000, 4000, then 8000), at most 1 request in flight during the ramp, `unusedBytes`, existing tests also with the ramp.

## Verification on the stick (profile build, Back to the Future, ×2)
From the start; resume without and with saved tracks; FF +30 s ×3; REW −10 s ×3; FF held for 3 s.
Criteria: 0 pauses in the first 60 s; from the start ready in ≤ 3.5 s; resume ready in ≤ 4.5 s with a buffer ≥ 3000 ms; after FF/REW ready in ≤ 2 s; `unused` ≤ 1 MB on short opens; memory within ~10 MB of today.

## Opus review (3 Dec)
Approved. Notes: the 64 MB cap (about 15 s at 35 Mbps, 6 s at 80 Mbps) limits the buffer before 50 s; if pauses remain, raise the byte cap, memory permitting. Ramp-up: first byte sooner (about 35-80 ms versus 60-200), cost about +60-180 ms per main open; on short opens about 384 KB are requested instead of 3 MB. If the jump turns out slow: `initialChunkSize` 256 KB.
