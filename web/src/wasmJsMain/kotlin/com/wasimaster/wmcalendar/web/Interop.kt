package com.wasimaster.wmcalendar.web

import kotlin.js.JsAny
import kotlin.js.Promise

// The Kotlin side of the bridge to the page. Each function is one js() call: most reach the
// global `wmcal` that resources/wmcal.js defines, where the browser work is done; the rest are
// small reads of plain JavaScript values. Kotlin/Wasm allows js() only as the whole body of a
// top-level function, with these types in its signature.

// ---- Plain JavaScript values ----

internal fun jsNewArray(): JsAny = js("[]")

internal fun jsPushNull(a: JsAny): Unit = js("{ a.push(null); }")

internal fun jsPushInt(a: JsAny, v: Int): Unit = js("{ a.push(v); }")

internal fun jsPushDouble(a: JsAny, v: Double): Unit = js("{ a.push(v); }")

internal fun jsPushString(a: JsAny, v: String): Unit = js("{ a.push(v); }")

/** A 64-bit integer, from its digits: sql.js binds a BigInt as SQLite's int64. */
internal fun jsPushBigInt(a: JsAny, digits: String): Unit = js("{ a.push(BigInt(digits)); }")

/** A notification button, as showNotification's actions want it. */
internal fun jsPushAction(a: JsAny, action: String, title: String): Unit = js("{ a.push({ action: action, title: title }); }")

internal fun jsLength(a: JsAny): Int = js("a.length")

internal fun jsAt(a: JsAny, i: Int): JsAny? = js("a[i]")

/** Any JavaScript value as text, String(v). */
internal fun jsToText(v: JsAny): String = js("String(v)")

internal fun jsTruthy(v: JsAny?): Boolean = js("!!v")

/** o[key] as text; '' when missing. */
internal fun jsText(o: JsAny, key: String): String = js("(o[key] == null ? '' : String(o[key]))")

internal fun jsTextOrNull(o: JsAny, key: String): String? = js("(o[key] == null ? null : String(o[key]))")

internal fun jsProp(o: JsAny, key: String): JsAny? = js("(o[key] == null ? null : o[key])")

/** 0 for null, 1 for a number, 2 for anything else (text, or an integer too large for a number, as its digits). */
internal fun jsCellKind(row: JsAny, i: Int): Int = js("(row[i] == null ? 0 : (typeof row[i] === 'number' ? 1 : 2))")

internal fun jsCellNumber(row: JsAny, i: Int): Double = js("row[i]")

internal fun jsCellText(row: JsAny, i: Int): String = js("String(row[i])")

internal fun jsEncodeUriComponent(s: String): String = js("encodeURIComponent(s)")

/** The lower-case host of an http(s) address; null for anything else. */
internal fun jsHttpHost(url: String): String? = js(
    "(function () { try { var u = new URL(url); return (u.protocol === 'http:' || u.protocol === 'https:') ? u.hostname.toLowerCase() : null; } catch (e) { return null; } })()"
)

internal fun jsPageHost(): String = js("location.hostname.toLowerCase()")

// ---- localStorage (the settings) ----

internal fun lsGet(key: String): String? = js("(function () { try { return localStorage.getItem(key); } catch (e) { return null; } })()")

internal fun lsSet(key: String, value: String): Unit = js(
    "{ try { localStorage.setItem(key, value); } catch (e) { console.warn('WM Calendar: a setting was not kept', e); } }"
)

internal fun lsRemove(key: String): Unit = js("{ try { localStorage.removeItem(key); } catch (e) { } }")

/** Every key that starts with [prefix], as a JS array of strings. */
internal fun lsKeys(prefix: String): JsAny = js(
    "(function () { var out = []; try { for (var i = 0; i < localStorage.length; i++) { var k = localStorage.key(i); if (k != null && k.indexOf(prefix) === 0) out.push(k); } } catch (e) { } return out; })()"
)

// ---- wmcal.js: storage ----

internal fun bridgeOpenDb(): Promise<JsAny?> = js("wmcal.openDb()")

internal fun bridgeSqlExec(sql: String, args: JsAny): String? = js("wmcal.sqlExec(sql, args)")

internal fun bridgeSqlInsert(sql: String, args: JsAny): JsAny = js("wmcal.sqlInsert(sql, args)")

internal fun bridgeSqlQuery(sql: String, args: JsAny): JsAny = js("wmcal.sqlQuery(sql, args)")

internal fun bridgeDbChanged(): Unit = js("{ wmcal.dbChanged(); }")

internal fun bridgeSecretGet(name: String): Promise<JsAny?> = js("wmcal.secretGet(name)")

internal fun bridgeSecretPut(name: String, value: String?): Promise<JsAny?> = js("wmcal.secretPut(name, value)")

// ---- wmcal.js: the rest of the platform ----

internal fun bridgeOpenFiles(accept: String, multiple: Boolean): Promise<JsAny?> = js("wmcal.openFiles(accept, multiple)")

internal fun bridgeSaveFile(name: String, mimeType: String, latin1: String): Promise<JsAny?> = js("wmcal.saveFile(name, mimeType, latin1)")

internal fun bridgeOpenUrl(url: String): Unit = js("{ wmcal.openUrl(url); }")

internal fun bridgeCopyText(text: String): Unit = js("{ wmcal.copyText(text); }")

internal fun bridgeFocus(): Unit = js("{ try { window.focus(); } catch (e) { } }")

internal fun bridgeRequestNotifications(): Promise<JsAny?> = js("wmcal.requestNotifications()")

internal fun bridgeNotify(id: String, title: String, body: String, actions: JsAny, urgent: Boolean, silent: Boolean): Unit =
    js("{ wmcal.notify(id, title, body, actions, urgent, silent); }")

internal fun bridgeCancelNotice(id: String): Unit = js("{ wmcal.cancelNotice(id); }")

internal fun bridgeOAuthRedirectUri(): String = js("wmcal.oauthRedirectUri()")

internal fun bridgeOAuthAwait(authorizationUrl: String): Promise<JsAny?> = js("wmcal.oauthAwait(authorizationUrl)")

internal fun bridgeConfig(key: String): String = js("wmcal.config(key)")

internal fun bridgeRegisterServiceWorker(): Unit = js("{ wmcal.registerServiceWorker(); }")

internal fun bridgeBooted(): Unit = js("{ wmcal.booted(); }")

internal fun bridgeBootFailed(message: String): Unit = js("{ wmcal.bootFailed(message); }")

/**
 * What the page tells the app: a notification pressed (button "" for the notification itself),
 * a calendar address to subscribe to, text for quick add, a file opened with the app (its bytes
 * as latin1 text), and another tab's save loaded.
 */
internal fun bridgeSetHandlers(
    notice: (String, String) -> Unit,
    subscribe: (String) -> Unit,
    quickAdd: (String) -> Unit,
    file: (String, String, String) -> Unit,
    externalChange: () -> Unit,
): Unit = js("{ wmcal.setHandlers({ notice: notice, subscribe: subscribe, quickAdd: quickAdd, file: file, external: externalChange }); }")

// ---- Bytes ----
// Across the bridge as text with one character per byte, which crosses in one copy.

internal fun bytesToLatin1(bytes: ByteArray): String =
    CharArray(bytes.size) { (bytes[it].toInt() and 0xFF).toChar() }.concatToString()

internal fun latin1ToBytes(text: String): ByteArray = ByteArray(text.length) { text[it].code.toByte() }
