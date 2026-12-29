# Third-party notices

Encircle's own source code is licensed under the [Apache License 2.0](LICENSE). The APK also contains the components below, each under its own license. Versions are defined in [`gradle/libs.versions.toml`](gradle/libs.versions.toml).

| Component | Used for | License |
| --- | --- | --- |
| [zxing-cpp](https://github.com/zxing-cpp/zxing-cpp) (`io.github.zxing-cpp:android`) | Barcode and QR code detection | Apache-2.0 |
| [Google ML Kit Text Recognition](https://developers.google.com/ml-kit/vision/text-recognition/v2/android) (`com.google.mlkit:text-recognition`) | On-device text recognition (OCR) | Proprietary, [ML Kit Terms of Service](https://developers.google.com/ml-kit/terms) |
| Google Play services support libraries (`com.google.android.gms:*`), Firebase components and encoders (`com.google.firebase:*`), Google Data Transport (`com.google.android.datatransport:*`), ODML image (`com.google.android.odml:image`) | Pulled in by ML Kit | Proprietary or Apache-2.0, distributed under the ML Kit terms |
| [AndroidX](https://developer.android.com/jetpack/androidx) (Core, Activity, Lifecycle) and [Jetpack Compose](https://developer.android.com/compose) (UI, Foundation, Material 3) | User interface | Apache-2.0 |
| [Kotlin standard library](https://github.com/JetBrains/kotlin), [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines), kotlinx.serialization | Language runtime | Apache-2.0 |
| [Material Design icons](https://github.com/google/material-design-icons) | Icons in `app/src/main/res/drawable` | Apache-2.0 |
| [AboutLibraries](https://github.com/mikepenz/AboutLibraries) (`com.mikepenz:aboutlibraries-*`) | Licenses page in the app | Apache-2.0 |
| [The Hitchhiker's Guide to the Fediverse](https://github.com/thanksstevenkim/the-hitchhikers-guide-to-the-fediverse) | List of Fediverse instances, linked in `fediverse/instances` | MIT, see [below](#the-hitchhikers-guide-to-the-fediverse) |
| [delightful fediverse clients](https://codeberg.org/fediverse/delightful-fediverse-clients) | List of Fediverse apps, linked in `fediverse/clients` | CC0-1.0 |
| CameraX (`androidx.camera:*`), including libyuv | Pulled in by zxing-cpp | Apache-2.0 and BSD-3-Clause, see [below](#libyuv) |
| Guava ListenableFuture, AutoValue annotations | Pulled in by AndroidX and ML Kit | Apache-2.0 |

The app shows the same information under *Open source licenses* on its start page. That list is generated from the Gradle dependencies at build time; everything else is described in [`config/aboutlibraries`](config/aboutlibraries).

Build and test tooling (Android Gradle Plugin, Gradle, JUnit) is not shipped in the APK.

## About Google ML Kit

ML Kit is free to use but not open source. Encircle uses the bundled text model, which runs entirely on the device and needs neither Google Play services nor a network connection. The app removes the network permissions that ML Kit declares, so ML Kit cannot send usage statistics.

Because ML Kit is proprietary, Encircle does not qualify for F-Droid's main repository. A build flavour with an open-source OCR engine would change that, and contributions in that direction are welcome.

## The Hitchhiker's Guide to the Fediverse

```text
MIT License

Copyright (c) 2025 Steven "thx" Kim

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## libyuv

```text
Copyright 2011 The LibYuv Project Authors. All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are
met:

  * Redistributions of source code must retain the above copyright
    notice, this list of conditions and the following disclaimer.

  * Redistributions in binary form must reproduce the above copyright
    notice, this list of conditions and the following disclaimer in
    the documentation and/or other materials provided with the
    distribution.

  * Neither the name of Google nor the names of its contributors may
    be used to endorse or promote products derived from this software
    without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
"AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT
LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR
A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT
HOLDER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL,
SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT
LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE,
DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY
THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
(INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
```

## Trademarks

"Circle to Search", "Android", "Google Play" and "Material You" are trademarks of Google LLC. Encircle is not affiliated with or endorsed by Google.
