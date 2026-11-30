# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile
# --- BitcoinTicker keep rules (R8 on since 1.8.x) ---
# The exchange list and price lookup find the private static getPriceFrom<Exchange>() methods by NAME via reflection.
-keepclassmembers class com.fiospace.bitcointicker.BitcoinPriceWrapper {
    static java.math.BigDecimal getPriceFrom*();
}
# Gson fills the OpenWeather models by field name (Retrofit + GsonConverterFactory).
-keep class com.fiospace.bitcointicker.WeatherResponse { *; }
-keep class com.fiospace.bitcointicker.Weather { *; }
-keep class com.fiospace.bitcointicker.Main { *; }
-keep class com.fiospace.bitcointicker.Coord { *; }
# The bundled bitcoin_price_fetcher jar names its data source classes in strings; leave it untouched.
-keep class com.fiospace.bitcoin_price_fetcher.** { *; }
-dontwarn javax.annotation.**
