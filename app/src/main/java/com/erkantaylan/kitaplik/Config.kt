package com.erkantaylan.kitaplik

/**
 * The dev library is served from the workstation and reached over the adb
 * reverse tunnel, so the device talks to localhost and nothing depends on the
 * machine's LAN address:
 *
 *   cd ~/Desktop/projects/reading/library && python3 -m http.server 8090
 *   adb reverse tcp:8090 tcp:8090
 *
 * Only debug builds offer it.
 */
const val DEV_LIBRARY_URL = "http://localhost:8090"
