package com.opendroid.ai

import android.app.Application

/**
 * Robolectric must not start the production application: its superclass opens the bVNC SQLCipher
 * database, which requires Android's native libsqlcipher and is unavailable in the host JVM.
 * Instrumented tests continue to use the real production application.
 */
class RobolectricTestApplication : Application()
