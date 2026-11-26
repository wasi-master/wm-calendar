package com.wasimaster.wmcalendar.capi

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.toKString
import platform.posix.free
import kotlin.native.CName

/*
 * The C API. Four calls; everything else is JSON (native/API.md):
 *
 *   char *wmcal_open(const char *data_dir);
 *   char *wmcal_call(const char *method, const char *args_json);
 *   void  wmcal_free(char *ptr);
 *   void  wmcal_close(void);
 *
 * Every string returned is the caller's, to give back with wmcal_free. Nothing throws across
 * the boundary: a failure is an answer with "state": "error".
 */

@CName("wmcal_open")
fun wmcalOpen(dataDir: CPointer<ByteVar>?): CPointer<ByteVar>? = CStrings.out(
    try {
        Core.open(dataDir?.toKString().orEmpty())
    } catch (t: Throwable) {
        FALLBACK
    },
)

@CName("wmcal_call")
fun wmcalCall(method: CPointer<ByteVar>?, argsJson: CPointer<ByteVar>?): CPointer<ByteVar>? = CStrings.out(
    try {
        Core.call(method?.toKString().orEmpty(), argsJson?.toKString())
    } catch (t: Throwable) {
        FALLBACK
    },
)

@CName("wmcal_free")
fun wmcalFree(ptr: CPointer<ByteVar>?) {
    if (ptr != null) free(ptr)
}

@CName("wmcal_close")
fun wmcalClose() {
    try {
        Core.close()
    } catch (t: Throwable) {
        // Closing is best effort; the process is ending.
    }
}

/** What is answered if even building the error answer failed. */
private const val FALLBACK = "{\"state\":\"error\",\"error\":\"failed\",\"message\":\"\"}"
