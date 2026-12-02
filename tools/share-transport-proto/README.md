# Screen-share transport prototype (§82.5)

Feasibility sample only — nothing in the app uses this. It
answers one question with measurements where measurements are
possible: if the screen-share media path ever moves off WebRTC
onto a self-built channel, what does the channel itself cost,
and what stands in the way?

## What was built

`share_proto.py` (Python standard library only) models the
smallest honest version of a self-built relay channel:

- A framing layer of our own: 2-byte magic, sequence number,
  sender microsecond timestamp, payload length.
- A room relay: senders publish to a room, the relay forwards
  each frame to the room's receiver. One process, asyncio,
  plain TCP on loopback.
- A sender that models the §82.4 capture spec: 720×1280 at
  30 fps, ~1.5 Mbps average (6,250-byte average frames, a
  48 KB keyframe every 60 frames).
- A receiver that measures per-frame latency (sender clock ==
  receiver clock on one machine, so these numbers isolate the
  pipeline), jitter and sequence loss.

Run it with `bash run_proto.sh` (20-second runs by default).

## Measured (loopback, this machine)

Single session, 20 s:

- 612 frames sent, 611 received, **0 lost** by sequence
  (the last frame was still in flight when the window closed).
- End-to-end latency through framing + relay + forwarding:
  **avg 0.55 ms, p50 0.51 ms, p95 0.74 ms, max 6.6 ms**.
- Jitter avg **0.15 ms**.

Four concurrent sessions through the same single relay
process:

- **0 lost frames** in every session.
- p50 latency unchanged (~0.5 ms); p95 rose to 15–27 ms and
  jitter to ~3.5–4 ms. This machine is a shared 1.5-vCPU VM
  under CPU throttling and the run's wall clock stretched
  noticeably — read the p95 rise as "contention on a small
  shared box", not as a property of the design. Even taken at
  face value it stays well below one frame interval (33 ms).

Conclusion from the measurements: **the channel itself is not
the problem.** Framing, relaying and forwarding add
sub-millisecond to low-millisecond latency and no loss on a
local path. A self-built relay is cheap to run and simple to
operate at this scale.

## Reasoned (not measured here)

- **Wide-area latency dominates.** Two phones in different
  cities add their network RTT (typically tens of ms on 4G/5G,
  worse cross-carrier) no matter what carries the media. The
  relay's own contribution measured above is noise next to
  that.
- **Direct phone-to-phone sockets are effectively out.** Both
  ends sit behind carrier-grade NAT on mobile data (and often
  symmetric NAT / restrictive home routers on Wi-Fi), so
  unsolicited inbound connections do not arrive. Making
  direct sockets work means re-implementing hole punching,
  keepalives and fallback logic — i.e. re-building the hard
  half of WebRTC, worse.
- **A standing relay is therefore mandatory** for a self-built
  channel: one small server, reachable by both ends, that
  forwards encrypted frames. Cost shape: bandwidth, not CPU.
  One 720p share session at ~1.5 Mbps costs roughly
  2 × 1.5 Mbps of relay throughput (in + out) ≈ 0.7 GB per
  hour of sharing; the relay process itself is trivial (this
  prototype's single Python process carried four sessions).
- **What WebRTC already gives for free** and a self-built
  channel must re-earn: NAT traversal (STUN/ICE) with direct
  peer-to-peer paths when the network allows (no relay
  bandwidth bill at all in those cases), congestion control,
  adaptive bitrate, jitter buffering, and DTLS encryption.
  The current call/share path uses WebRTC with STUN only;
  its known gap is the no-TURN fallback for hostile NATs —
  a relay added *to* WebRTC (TURN) solves that gap without
  giving up the rest.
- End-to-end encryption note: share media is currently
  carried by WebRTC's DTLS-SRTP between the two devices. A
  relay channel would forward ciphertext only if media is
  encrypted end-to-end above the channel (e.g. frame-level
  encryption with the conversation's keys) — doable, but it
  is real design work, not a detail.

## Recommendation

Keep WebRTC for calls and screen share. If a future version
wants the transport "self-built", the measured evidence says
the honest version of that wish is: run our own relay
infrastructure (TURN first — it plugs into the existing
WebRTC path and closes the NAT gap), rather than replacing
the media stack with raw sockets, which re-buys every solved
problem above for no measured latency win. Full replacement
only makes sense if a requirement appears that WebRTC cannot
meet; none is known today.
