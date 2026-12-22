# Shrink unreachable classes without rewriting Compose or coroutine bytecode.
-dontoptimize
-keepattributes *Annotation*,InnerClasses,EnclosingMethod,Signature

# OkHttp probes these optional providers and Android classes on the classpath.
-dontwarn android.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
# AtomicFU changes the enclosing method descriptor of this generated coroutine.
-dontwarn io.ktor.network.sockets.SocketBase$attachFor$1
# Ktor and coroutines load engines and dispatchers via ServiceLoader.
-keep class * implements io.ktor.client.HttpClientEngineContainer { *; }
-keep class * implements kotlinx.coroutines.internal.MainDispatcherFactory { *; }
-keep class * implements kotlinx.coroutines.CoroutineExceptionHandler { *; }
-keep class io.github.sudosz.azarakhsh.**$$serializer { *; }
-keepclassmembers class io.github.sudosz.azarakhsh.** { *** Companion; *** serializer(...); }
