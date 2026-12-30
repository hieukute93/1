# ZaloPet — nuôi pet chibi trong Zalo (Xposed / LSPosed, không build lại Zalo)

Module Xposed thêm một **pet chibi nổi** vào mọi màn hình Zalo (`com.zing.zalo`) mà **không sửa APK Zalo**.
Cách tiếp cận dựa trên 2 repo tham chiếu:

- `ElectroHeavenVN/ZaloXposed` — module Xposed/LSPosed độc lập, hook runtime, menu cài đặt trong app module, hỗ trợ cả bản root và không root (Morphe/NPatch).
- `amarinne/zalo-patch` — adapter hook tách khỏi API framework, state lưu ở process của app module và Zalo đọc qua `ContentProvider` (`ConfigProvider`).

Linh vật & chuyển động SVG: [DatNguyen0909/KuroLab](https://github.com/DatNguyen0909/KuroLab) — **24 linh vật chibi**.
Repo KuroLab công khai chỉ phát hành **6 trạng thái gốc mỗi linh vật** (`idle`, `typing`, `thinking`, `done`, `pet`, `action` — 144 SVG).
ZaloPet hỗ trợ **48 trạng thái/linh vật** (1.152 SVG): 6 trạng thái gốc cộng 42 biểu cảm/động tác lấy từ gói KuroLab đầy đủ (không nằm trong repo này — xem mục *Build* và *Bản quyền*).

## Tính năng

- **Pet nổi trong Zalo**: hiển thị trên mọi Activity của Zalo (trừ màn hình splash/camera/call/login…), vẽ bằng WebView trong suốt nên giữ nguyên CSS animation gốc của KuroLab (blink, breath, tail, gõ phím, hiệu ứng…).
- **Phản ứng theo hành vi trong Zalo**:
  - đang gõ tin nhắn → `typing`
  - xoá trắng ô nhập sau khi gõ (gửi tin) → `done`
- **Tự hành động trong Zalo**: sau khi pet gắn vào Zalo, một vòng lặp tự động lần lượt diễn **ngẫu nhiên trong 48 trạng thái** (`typing`, `thinking`, `done`, `pet`, `action`, `angry`, `run`, `fly`, `sleepy`, …) mỗi 4–10 giây, không trùng trạng thái liền trước, rồi quay về `idle` — **mỗi lần đổi biểu cảm là pet tự đi (trượt + nhún) sang chỗ khác**.
- **Tương tác trong Zalo** (chạm vào pet):
  - Chạm 1 lần → vuốt ve: pet diễn `pet`, ♥ +1.
  - Chạm 2 lần (nhấn đôi, trong 450ms) → pet **di chuyển sang vị trí khác** (đổi cả ngang lẫn dọc), diễn ngẫu nhiên một trong các sticker `teleport` (dịch chuyển tức thời), `run` (chạy), `fly` (bay), `walk` (đi bộ) — tốc độ trượt khớp với sticker (teleport gần như tức thời, đi bộ chậm nhất).
  - Giữ ~0.5s → **mở app ZaloPet**.
  - Kéo để di chuyển, thả tay tự bám mép trái/phải, tránh thanh điều hướng và cutout.
- **Nhớ vị trí pet**: vị trí được lưu (chuẩn hoá 0..1) vào state của app module, nên khi Zalo tạm dừng/mở lại hoặc chuyển Activity, pet xuất hiện lại đúng chỗ cũ thay vì reset về góc màn hình.
- **Nuôi pet** (thao tác trong app ZaloPet):
  - `Lv` tăng theo hảo cảm (25 ♥ / cấp).
  - Cho ăn (+5 ♥, hồi no, cooldown 20 phút); độ đói giảm 15%/giờ từ lần ăn gần nhất.
- **App ZaloPet**: xem trước linh vật (**48 trạng thái** — chip cuộn ngang + nút 🎲 ngẫu nhiên), chọn trong 24 linh vật, bật/tắt, chỉnh kích thước 48–120dp, xem Lv/♥/độ đói, nút Vuốt ve / Cho ăn / Reset, hiển thị trạng thái module đã nạp vào Zalo hay chưa. Kích thước mặc định 64dp; mức nhỏ nhất tương đương vùng nút gửi/thư viện khoảng 48dp; riêng trạng thái `action` (viewBox 260×95) mở rộng chiều ngang lên 2.4 lần kích thước pet. Có nút **Áp dụng vào Zalo** và **Buộc dừng & mở lại Zalo** để nạp cấu hình mới (thử `su am force-stop`, fallback `killBackgroundProcesses`).

## Cách hoạt động (vì sao không cần build lại Zalo)

```
Zalo khởi động
  └─ LSPosed/LSPatch nạp APK module vào process com.zing.zalo
       └─ assets/xposed_init -> com.ez.zalopet.xposed.XposedInit
            ├─ hook Activity.onResume / onPause / onDestroy   (lớp framework, không phải symbol bị obfuscate)
            └─ hook TextView.onTextChanged                    (phát hiện đang gõ / gửi tin)
                 ├─ PetController gắn PetHost vào decorView của Activity
                 │    └─ PetHost: WebView trong suốt render SVG KuroLab (inline HTML, đọc từ APK module qua ZipFile)
                 └─ PetClient gọi ContentResolver.call("content://com.ez.zalopet.config", ...)
                      └─ PetConfigProvider (app ZaloPet) đọc/ghi SharedPreferences, trả state về Zalo
```

- Không dùng DexKit/fingerprint và **không phụ thuộc tên lớp bị obfuscate của Zalo** → ít vỡ khi Zalo cập nhật; đổi lại chỉ can thiệp được ở mức framework/UI.
- `META-INF`-style khai báo module: `assets/xposed_init`, meta-data `xposedmodule`, `xposedminversion=82`, `xposedscope=com.zing.zalo` → chạy với Xposed API 82 (LSPosed, Vector, LSPatch, NPatch).
- App module tự hook `MainActivity.isModuleActive()` trong scope `com.ez.zalopet` để hiển thị trạng thái đang hoạt động (giống cách zalo-companion đã làm).

## Cấu trúc mã nguồn

```
app/src/main/assets/
  xposed_init                  # entry point cho framework
  mascots.json                 # 24 linh vật: id, tên, màu accent, sparkle
  stickers/<id>/<stage>.svg    # 48 trạng thái/linh vật, KHÔNG commit (xem .gitignore)
app/src/main/java/com/ez/zalopet/
  MainActivity.kt              # UI cài đặt + preview (hiện phiên bản app)
  PetStore.kt                  # state chuẩn (SharedPreferences, gồm pos_x/pos_y)
  PetDiagLog.kt                # log chẩn đoán trong app module
  PetConfigProvider.kt         # IPC content://com.ez.zalopet.config (state/set/pet/feed/reset/log/logs)
  shared/PetProtocol.kt        # hằng số dùng chung, công thức Lv/đói, STAGES (48)
  shared/Mascot.kt             # catalog JSON
  shared/PetHtml.kt            # dựng HTML inline 48 SVG + JS setStage()
  xposed/XposedInit.kt         # IXposedHookLoadPackage (Zalo + self-hook)
  xposed/PetHooks.kt           # hook Activity & TextView
  xposed/PetController.kt      # quản lý PetHost theo Activity
  xposed/PetHost.kt            # overlay: WebView, badge, auto stage loop (48 trạng thái), gestures (1-tap pet / 2-tap travel: teleport-run-fly-walk / hold=open app / drag), wander, lưu vị trí
  xposed/PetClient.kt          # client gọi provider (nền) + fallback
  xposed/PetEventBus.kt        # phát sự kiện typing/done/pet tới các host
  xposed/PetLog.kt             # logcat + forward log sang app module
tools/fetch-stickers.ps1       # copy/tải sticker vào assets (không commit)
build.ps1                      # build script (tự stage sang đường dẫn ASCII nếu cần)
gradlew / gradlew.bat          # Gradle wrapper 8.7
```

## Build

Yêu cầu: Android SDK (platform 34, build-tools 34), JDK 17, Gradle 8.7 (AGP 8.5.2, Kotlin 1.9.24).

```powershell
# tải sticker KuroLab về assets (chỉ cần chạy 1 lần trước khi build)
powershell -NoProfile -ExecutionPolicy Bypass -File tools\fetch-stickers.ps1
#   - Không truyền gì: tải 6 trạng thái gốc từ GitHub KuroLab.
#   - Có gói 48 trạng thái trên máy: -LocalSource <đường dẫn> (hoặc đặt env KUROLAB_PETS_DIR)

# build bằng toolchain local (script tự stage sang đường dẫn ASCII nếu thư mục chứa dấu tiếng Việt)
.\build.ps1                 # :app:assembleDebug -> dist\ZaloPet-debug.apk
```

`build.ps1` tìm JDK/SDK/Gradle theo thứ tự: biến môi trường `ANDROID_BUILD_TOOLS` (hoặc `ZALOPET_TOOLS`) → `%USERPROFILE%\android-build-tools` → `JAVA_HOME`/`ANDROID_HOME` + `gradlew.bat`/`gradle` trên PATH.

Hoặc dùng Gradle wrapper chuẩn: `.\gradlew.bat :app:assembleDebug` (cần `ANDROID_HOME` hoặc `local.properties` với `sdk.dir`).

APK debug sau khi build nằm ở `dist/ZaloPet-debug.apk` (ký debug keystore; `dist/` và sticker không nằm trong repo).

## Cài đặt

### Root (khuyến nghị)
1. Cài LSPosed / Vector.
2. Cài `ZaloPet-debug.apk`, bật module **ZaloPet**, chọn phạm vi **Zalo** (`com.zing.zalo`).
3. Force-stop Zalo rồi mở lại. Pet xuất hiện ở góc dưới-phải; cấu hình trong app ZaloPet.

### Không root (LSPatch / NPatch / Morphe)
1. Cài LSPatch (hoặc NPatch; Android 13+ có thể dùng bản canary mới).
2. Patch Zalo ở **manager mode** (NPatch: signature bypass **Extreme / Lv3**), cài Zalo đã patch (sẽ phải gỡ Zalo gốc → mất dữ liệu local) và cài ZaloPet trong cùng user.
3. Mở manager, bật ZaloPet cho Zalo đã patch. Force-stop Zalo rồi mở lại.

## Mã nguồn

Repo GitHub: https://github.com/hieukute93/zalo-pet (nhánh `main`). Các file được commit: mã nguồn Kotlin, manifest, resources, `tools/`, `gradlew`, `build.ps1`, `README.md`. `.gitignore` loại `dist/`, `app/src/main/assets/stickers/`, `local.properties`, `build/`, `.gradle/` — **không đẩy sticker KuroLab lên GitHub** (lý do bản quyền ở dưới).

```powershell
git clone https://github.com/hieukute93/zalo-pet.git
cd zalo-pet
# lấy sticker (6 trạng thái gốc từ GitHub; hoặc -LocalSource nếu có gói 48 trạng thái)
powershell -NoProfile -ExecutionPolicy Bypass -File tools\fetch-stickers.ps1
.\build.ps1
```

Khi sửa code: `git add -A; git commit -m "..."; git push` (remote `origin` đã trỏ sẵn).

## Giới hạn / lưu ý

- APK đã build và kiểm tra tĩnh (manifest, class trong dex, asset, chữ ký v2); đã cài thử trên máy thật qua Morphe/NPatch. Khi cần chẩn đoán, mở app ZaloPet xem mục **Nhật ký từ Zalo** (log mốc `gestures v4` xác nhận bản module đang chạy; `double-tap: travel` + `travel: <stage>` + `wander: x=… y=…` khi đúp).
- Pet phản ứng theo `EditText` đang focus bất kỳ trong Zalo (ô chat, ô tìm kiếm, ô đăng nhập…) và coi "text → rỗng trong 4s" là gửi tin; đây là heuristic phía framework, không đọc dữ liệu gửi đi.
- Tên Activity bị loại trừ theo từ khoá (`Splash`, `Camera`, `Call`, …) trong `PetController.EXCLUDED_ACTIVITY_WORDS`; Zalo đổi tên màn hình có thể cần chỉnh danh sách.
- Ẩn/hiện pet, cho ăn, đổi linh vật làm trong app ZaloPet (trong Zalo còn lại: chạm, vuốt, giữ, kéo).
- Pet dùng WebView của Zalo để render SVG; thiết bị không có WebView sẽ không hiển thị pet (chỉ ghi log `ZaloPet`).
- **Bản quyền linh vật (KuroLab)**: theo [LICENSE của KuroLab](https://github.com/DatNguyen0909/KuroLab/blob/main/LICENSE) — *© 2026 KuroLab. All Rights Reserved, Free for Personal Use*: chỉ được tải/cài/dùng cho mục đích **cá nhân, phi thương mại**; **không được** bán lại, phân phối lại, cấp phép lại hoặc bundle sticker/audio (hoặc bản sửa đổi) trong sản phẩm thương mại hay phi thương mại nếu chưa có văn bản đồng ý trước từ KuroLab. Vì vậy thư mục `assets/stickers/` không nằm trong repo (`.gitignore`) và được đưa vào máy bằng `tools/fetch-stickers.ps1`; chỉ dùng cho bản build cá nhân. Phần code hook/UI của dự án này độc lập với sticker.
- Không liên kết với Zalo/VNG hay KuroLab; việc dùng module có thể vi phạm ToS của Zalo, tự chịu rủi ro.
