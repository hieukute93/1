# ZaloPet — nuôi pet chibi trong Zalo (Xposed / LSPosed, không build lại Zalo)

Module Xposed thêm một **pet chibi nổi** vào mọi màn hình Zalo (`com.zing.zalo`) mà **không sửa APK Zalo**.
Cách tiếp cận dựa trên 2 repo tham chiếu:

- `ElectroHeavenVN/ZaloXposed` — module Xposed/LSPosed độc lập, hook runtime, menu cài đặt trong app module, hỗ trợ cả bản root và không root (Morphe/NPatch).
- `amarinne/zalo-patch` — adapter hook tách khỏi API framework, state lưu ở process của app module và Zalo đọc qua `ContentProvider` (`ConfigProvider`).

Linh vật & chuyển động SVG: [DatNguyen0909/KuroLab](https://github.com/DatNguyen0909/KuroLab) (24 linh vật × 6 trạng thái).

## Tính năng

- **Pet nổi trong Zalo**: hiển thị trên mọi Activity của Zalo (trừ màn hình splash/camera/call/login…), vẽ bằng WebView trong suốt nên giữ nguyên CSS animation gốc của KuroLab (blink, breath, tail, gõ phím, hiệu ứng…).
- **Phản ứng theo hành vi trong Zalo**:
  - đang gõ tin nhắn → `typing`
  - xoá trắng ô nhập sau khi gõ (gửi tin) → `done`
- **Tự hành động trong Zalo**: sau khi pet gắn vào Zalo, một vòng lặp tự động lần lượt diễn các động tác có sẵn trong app (`typing`, `thinking`, `done`, `pet`, `action`) mỗi 4–10 giây, không trùng động tác liền trước, rồi quay về `idle`.
- **Tương tác trong Zalo** (chạm vào pet):
  - Chạm (tap) → vuốt ve: pet diễn `pet`, ♥ +1, rồi **tự đi (trượt + nhún) sang chỗ khác** để bạn tương tác tiếp ở vị trí mới (sticker KuroLab không có frame đi bộ nên dùng animation trượt thay thế).
  - Nhấn đôi (double-tap) → mở app ZaloPet.
  - Nhấn giữ ~0.5s → menu tương tác: Cho ăn / Vuốt ve / Biểu diễn / Đổi linh vật / Mở cài đặt / Ẩn pet. Nếu bật cài đặt **"Giữ lâu để mở app ZaloPet"** thì nhấn giữ mở app thay cho menu.
  - Kéo để di chuyển, thả tay tự bám mép trái/phải, tránh thanh điều hướng và cutout.
- **Nuôi pet** (thao tác trong app ZaloPet):
  - `Lv` tăng theo hảo cảm (25 ♥ / cấp).
  - Cho ăn (+5 ♥, hồi no, cooldown 20 phút); độ đói giảm 15%/giờ từ lần ăn gần nhất.
  - Kéo để di chuyển, thả tay tự bám mép trái/phải, tránh thanh điều hướng và cutout.
- **App ZaloPet**: xem trước linh vật (6 trạng thái), chọn trong 24 linh vật, bật/tắt, chỉnh kích thước 48–120dp, xem Lv/♥/độ đói, nút Vuốt ve / Cho ăn / Reset, hiển thị trạng thái module đã nạp vào Zalo hay chưa. Kích thước mặc định 64dp; mức nhỏ nhất tương đương vùng nút gửi/thư viện khoảng 48dp; riêng màn biểu diễn mở rộng chiều ngang lên 2.4 lần kích thước pet. Có nút **Áp dụng vào Zalo** và **Buộc dừng & mở lại Zalo** để nạp cấu hình mới (thử `su am force-stop`, fallback `killBackgroundProcesses`).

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
  stickers/<id>/<stage>.svg    # tải bằng tools/fetch-stickers.ps1 (không commit)
app/src/main/java/com/ez/zalopet/
  MainActivity.kt              # UI cài đặt + preview
  PetStore.kt                  # state chuẩn (SharedPreferences)
  PetConfigProvider.kt         # IPC content://com.ez.zalopet.config (state/set/pet/feed/reset/log/logs)
  shared/PetProtocol.kt        # hằng số dùng chung, công thức Lv/đói
  shared/Mascot.kt             # catalog JSON
  shared/PetHtml.kt            # dựng HTML inline 6 SVG + JS setStage()
  xposed/XposedInit.kt         # IXposedHookLoadPackage (Zalo + self-hook)
  xposed/PetHooks.kt           # hook Activity & TextView
  xposed/PetController.kt      # quản lý PetHost theo Activity
  xposed/PetHost.kt            # overlay: WebView, badge, auto stage loop, gestures (tap/double/hold/drag), wander
  xposed/PetClient.kt          # client gọi provider (nền) + fallback
  xposed/PetEventBus.kt        # phát sự kiện typing/done/pet tới các host
```

## Build

Yêu cầu: Android SDK (platform 34, build-tools 34), JDK 17, Gradle 8.7 (AGP 8.5.2, Kotlin 1.9.24).

```powershell
# tải sticker KuroLab về assets (chỉ cần chạy 1 lần)
powershell -NoProfile -ExecutionPolicy Bypass -File tools\fetch-stickers.ps1

# build bằng toolchain local (script tự stage sang đường dẫn ASCII nếu thư mục chứa dấu tiếng Việt)
.\build.ps1                 # :app:assembleDebug -> dist\ZaloPet-debug.apk
```

Hoặc dùng Gradle chuẩn: `gradle :app:assembleDebug` (cần `ANDROID_HOME` / `local.properties`).

APK debug đã build sẵn: `dist/ZaloPet-debug.apk` (ký v2 bằng debug keystore).

## Cài đặt

### Root (khuyến nghị)
1. Cài LSPosed / Vector.
2. Cài `ZaloPet-debug.apk`, bật module **ZaloPet**, chọn phạm vi **Zalo** (`com.zing.zalo`).
3. Force-stop Zalo rồi mở lại. Pet xuất hiện ở góc dưới-phải; cấu hình trong app ZaloPet.

### Không root (LSPatch / NPatch / Morphe)
1. Cài LSPatch (hoặc NPatch; Android 13+ có thể dùng bản canary mới).
2. Patch Zalo ở **manager mode** (NPatch: signature bypass **Extreme / Lv3**), cài Zalo đã patch (sẽ phải gỡ Zalo gốc → mất dữ liệu local) và cài ZaloPet trong cùng user.
3. Mở manager, bật ZaloPet cho Zalo đã patch. Force-stop Zalo rồi mở lại.

## Giới hạn / lưu ý

- Đã build và kiểm tra APK (manifest, class dex, asset, chữ ký v2, logic JS chuyển stage); **chưa chạy thử trên thiết bị** vì phiên này không có thiết bị ADB nào kết nối — cần cài lên máy thật để xác nhận overlay trong Zalo.
- Pet phản ứng theo `EditText` đang focus bất kỳ trong Zalo (ô chat, ô tìm kiếm, ô đăng nhập…) và coi "text → rỗng trong 4s" là gửi tin; đây là heuristic phía framework, không đọc dữ liệu gửi đi.
- Tên Activity bị loại trừ theo từ khoá (`Launcher`, `Splash`, `Camera`, `Call`, …) trong `PetController.EXCLUDED_ACTIVITY_WORDS`; Zalo đổi tên màn hình có thể cần chỉnh danh sách.
- Nếu bật lại pet trong app ZaloPet sau khi bấm "Ẩn pet (phiên này)", cần khởi động lại Zalo.
- Pet dùng WebView của Zalo để render SVG; thiết bị không có WebView sẽ không hiển thị pet (chỉ ghi log `ZaloPet`).
- **Bản quyền linh vật**: sticker/mascot của KuroLab thuộc KuroLab, chỉ được dùng cá nhân, không thương mại và **không được phân phối lại** trong sản phẩm khác nếu chưa có phép bằng văn bản. Vì vậy thư mục `assets/stickers/` không nằm trong repo (`.gitignore`) và được tải về máy bằng `tools/fetch-stickers.ps1`; chỉ dùng cho bản build cá nhân. Phần code hook/UI của dự án này độc lập với sticker.
- Không liên kết với Zalo/VNG hay KuroLab; việc dùng module có thể vi phạm ToS của Zalo, tự chịu rủi ro.
