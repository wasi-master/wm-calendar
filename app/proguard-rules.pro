# Settings and items are read by key and by JSON, never by reflection, so R8 may rename freely.
-keepattributes *Annotation*

# Glance runs a widget's actionRunCallback<T>() by Class.forName(name).getDeclaredConstructor()
# .newInstance(). Glance's own rule keeps the class but not its constructor, and R8's full mode
# then drops it: ToggleTaskAction and CheckInAction shipped with no <init>, so ticking a task or
# checking in a habit on a widget threw NoSuchMethodException in release only.
-keepclassmembers class * implements androidx.glance.appwidget.action.ActionCallback {
    public <init>();
}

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

# Ktor comes in with the shared sync and AI modules (the phone itself talks through OkHttp). Its
# debugger check reads java.lang.management, which Android does not have.
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
