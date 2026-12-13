// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

enum { kPacingSamples = 128 };
struct FramePacing {
  int64_t last_ns;
  int64_t frames;
  uint32_t intervals_us[kPacingSamples];
  unsigned count, next;
};

static inline void pacing_reset_interval(struct FramePacing* pacing) {
  pacing->last_ns = 0;
  pacing->count = pacing->next = 0;
}

static inline void pacing_note(struct FramePacing* pacing, int64_t latch_ns) {
  if (latch_ns <= pacing->last_ns) return;
  if (pacing->last_ns > 0) {
    const int64_t delta = latch_ns - pacing->last_ns;
    if (delta <= 250000000) {
      pacing->intervals_us[pacing->next] = (uint32_t)((delta + 500) / 1000);
      pacing->next = (pacing->next + 1) % kPacingSamples;
      if (pacing->count < kPacingSamples) ++pacing->count;
    } else {
      pacing_reset_interval(pacing);
    }
  }
  pacing->last_ns = latch_ns;
  ++pacing->frames;
}

static inline int pacing_compare(const void* a, const void* b) {
  const uint32_t x = *(const uint32_t*)a, y = *(const uint32_t*)b;
  return (x > y) - (x < y);
}

static inline uint32_t pacing_p95(const struct FramePacing* pacing, int64_t now_ns) {
  if (pacing->count < 12 || now_ns - pacing->last_ns > 500000000) return 0;
  uint32_t sorted[kPacingSamples];
  memcpy(sorted, pacing->intervals_us, pacing->count * sizeof sorted[0]);
  qsort(sorted, pacing->count, sizeof sorted[0], pacing_compare);
  const unsigned rank = (pacing->count * 95 + 99) / 100;
  return sorted[rank - 1];
}

