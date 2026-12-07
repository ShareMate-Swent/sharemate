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
# Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
# Firestore maps these model classes by reflection (toObject, and set() with an object): it needs
# their no-arg constructor and the getter and setter names, which become the document's field
# names. Without these rules R8 renames them, so a release build cannot read a household and would
# write obfuscated field names. Add here any new class passed to toObject() or written as an object.
-keepattributes Signature,*Annotation*
-keepclassmembers class com.android.sharemate.model.household.Household { *; }
-keepclassmembers class com.android.sharemate.model.item.Item { *; }
-keepclassmembers class com.android.sharemate.model.item.ItemImage { *; }
-keepclassmembers class com.android.sharemate.model.receipt.Receipt { *; }
-keepclassmembers enum com.android.sharemate.model.household.FridgeType { *; }
-keepclassmembers enum com.android.sharemate.model.item.ItemCategory { *; }
-keepclassmembers enum com.android.sharemate.model.item.ItemImageOrigin { *; }
-keepclassmembers enum com.android.sharemate.model.item.ItemSharing { *; }
-keepclassmembers enum com.android.sharemate.model.item.ItemStatus { *; }
