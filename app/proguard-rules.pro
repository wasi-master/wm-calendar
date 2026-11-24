# Settings and items are read by key and by JSON, never by reflection, so R8 may rename freely.
-keepattributes *Annotation*

# Move every class into one unnamed package: shorter names in the string pool and smaller dex.
-repackageclasses

# Kotlin's null checks on values coming from Java and on parameters of public functions. A
# null that slips past them still fails, as a NullPointerException where it is used; dropping
# the calls saves a call and a string at the head of nearly every function, across every library.
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    public static void checkNotNullParameter(java.lang.Object, java.lang.String);
    public static void checkNotNullExpressionValue(java.lang.Object, java.lang.String);
    public static void checkParameterIsNotNull(java.lang.Object, java.lang.String);
    public static void checkExpressionValueIsNotNull(java.lang.Object, java.lang.String);
    public static void checkReturnedValueIsNotNull(java.lang.Object, java.lang.String);
    public static void checkReturnedValueIsNotNull(java.lang.Object, java.lang.String, java.lang.String);
    public static void checkFieldIsNotNull(java.lang.Object, java.lang.String);
    public static void checkFieldIsNotNull(java.lang.Object, java.lang.String, java.lang.String);
}
