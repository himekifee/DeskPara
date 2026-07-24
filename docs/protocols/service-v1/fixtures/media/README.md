# Synthetic Service Media

These fixtures are generated, non-user test data. `synthetic-silence.wav` contains silence, `synthetic-image.jpg` is a solid-color 16x16 image, and `synthetic-video.mp4` is a silent solid-color AVC clip. DeskPara generated these files and dedicates them under CC0-1.0 as stated in `LICENSE.txt`. They contain no person, speech, provider response, credential, prompt, reply, or water name.

The checked-in bytes and hashes in `media-provenance-v1.json` are normative. They were generated with FFmpeg n8.1.2 and ImageMagick 7.1.2-27. `scripts/qa/generate-synthetic-service-media.sh` is a provenance aid, not a cross-version reproducibility claim; regeneration with a changed codec or image tool requires an explicit fixture and vector revision.
