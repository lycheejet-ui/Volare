# Data handling

The original profile is available beside the Android repository at:

    ../volare_input_profile/volare_input_profile_20261213.json

It is read-only, schema 1.0, and approximately 58 MiB in this workspace. The VIR reader opens it in place and streams one event at a time. Do not copy it into this directory, stage it, attach it to a build, or send its contents to a network service.

Generated reports contain only aggregate counts and metrics. Local personal model weights are stored under models/personal/ and ignored by Git. The current export has no touch coordinate, candidate exposure, or committed-word context fields.
