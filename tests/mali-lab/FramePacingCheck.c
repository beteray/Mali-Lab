// SPDX-License-Identifier: GPL-3.0-or-later
#include <assert.h>
#include <stdio.h>
#include "frame_pacing.h"

int main(void) {
  struct FramePacing stream = {0};
  int64_t time = 1000000000;
  pacing_note(&stream, 0);
  assert(stream.frames == 0);
  pacing_note(&stream, time);
  pacing_note(&stream, time);
  pacing_note(&stream, time - 1);
  assert(stream.frames == 1 && stream.count == 0);
  for (int i = 0; i < 120; ++i) {
    time += 8333333;
    pacing_note(&stream, time);
  }
  assert(stream.frames == 121 && pacing_p95(&stream, time) == 8333);
  assert(pacing_p95(&stream, time + 500000001) == 0);
  for (int i = 0; i < 128; ++i) {
    time += i % 10 == 0 ? 16666667 : 8333333;
    pacing_note(&stream, time);
  }
  assert(stream.count == kPacingSamples && pacing_p95(&stream, time) == 16667);
  for (int i = 0; i < 128; ++i) {
    time += 8333333;
    pacing_note(&stream, time);
  }
  assert(pacing_p95(&stream, time) == 8333);
  pacing_note(&stream, time += 260000000);
  assert(stream.count == 0 && pacing_p95(&stream, time) == 0);
  pacing_reset_interval(&stream);
  assert(stream.last_ns == 0 && stream.frames == 378);
  puts("8 native frame pacing checks passed.");
  return 0;
}

