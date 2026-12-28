# Unit tests

`java/com/chess/overlay` holds the tests. `java/android` holds small stand-ins for the Android classes the app touches
(rectangles, bitmaps, views, windows), so the tests run on a computer without a phone. They sit in front of Android's own
stub jar on the test classpath and never reach the APK.

- With Gradle: `(cd overlay-reviewer && ./gradlew testDebugUnitTest)`
- Without the Android SDK: `python3 verification/replay/run_replay.py --unit`
