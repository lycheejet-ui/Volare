# Benchmark protocol

Current latency numbers are Python host timings for feature construction plus model scoring. They are not Android measurements. A future Android prototype should use the same frozen candidate events for all models and report cold model load, warm inference p50/p95/p99, peak memory, serialized size, CPU-only behavior, and input-path scheduling impact. Keep phone, host, and emulator measurements distinct.
