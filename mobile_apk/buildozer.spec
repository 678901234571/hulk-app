[app]
title = HULK Sender
package.name = hulksender
package.domain = org.hulk
source.dir = .
source.include_exts = py,png,jpg,kv,atlas,json,txt
version = 1.0.0

requirements = python3,kivy==2.3.1,requests,urllib3,charset-normalizer,idna,certifi,openssl

orientation = portrait
fullscreen = 0

android.permissions = INTERNET,ACCESS_NETWORK_STATE
android.api = 34
android.minapi = 24
android.ndk = 25b
android.archs = arm64-v8a
android.skip_update = True
android.accept_sdk_license = True
android.allow_backup = True

p4a.branch = release-2024.01.21

[buildozer]
log_level = 2
warn_on_root = 1
