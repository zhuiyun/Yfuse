package tests.provider

import com.yfuse.harmony.entry.storage.YPreferencesReadResult
import com.yfuse.harmony.entry.storage.YSecureReadResult

// Host tests inject StringPreferenceStore. These link-only symbols always fail so
// an unintended call into native Preferences or Asset Store cannot appear to succeed.
@C
public func ypreferences_get(_: CString): YPreferencesReadResult {
    return YPreferencesReadResult(-5, CString(CPointer<UInt8>()))
}

@C
public func ypreferences_put(_: CString, _: CString): Int32 { -5 }

@C
public func ypreferences_free(_: CString): Unit {}

@C
public func ysecure_get(_: CString): YSecureReadResult {
    return YSecureReadResult(-5, CString(CPointer<UInt8>()))
}

@C
public func ysecure_put(_: CString, _: CString): Int32 { -5 }

@C
public func ysecure_remove(_: CString): Int32 { -5 }

@C
public func ysecure_free(_: CString): Unit {}

@C
public func ysecure_random_reference(): CString { CString(CPointer<UInt8>()) }
