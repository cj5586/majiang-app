# R8 开启后必须保留的反射信息：
# 1) Gson 直接按字段名读写 JSON（存档、接口响应），字段名不能被混淆；
# 2) Gson 解析带泛型的 Map/List（TypeToken）需要 Signature 属性；
# 3) 枚举按名字序列化，常量名不能改。
-keepclassmembers class com.majiang.app.majiang.** { <fields>; }
-keepclassmembers enum * { *; }
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken { *; }
-keepattributes Signature
-keepattributes *Annotation*
