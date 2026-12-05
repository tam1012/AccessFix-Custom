# AccessFix

**Tiếng Việt** | [English](README.en.md)

AccessFix giúp vào các trang web bị nhà mạng chặn theo tên miền (LinkedIn, Quora, Medium, Reddit, BBC…) **mà không cần VPN**: không đổi IP, không gửi lưu lượng đi máy chủ nào, các trang khác giữ nguyên tốc độ.

| | Windows | Android |
|---|---|---|
| Yêu cầu | Windows 10/11, chạy file `.exe`, không cần cài thêm | Android 10 trở lên |
| Tải về | `AccessFix.exe` trong [Releases](https://github.com/tam1012/AccessFix-Custom/releases) | `AccessFix-Android.apk` trong [Releases](https://github.com/tam1012/AccessFix-Custom/releases) |
| Cách dùng | Công tắc bật/tắt, thu nhỏ xuống khay hệ thống | Công tắc bật/tắt, chạy nền kèm thông báo |

> **Miễn trừ trách nhiệm:** công cụ chỉ xử lý lưu lượng ngay trên máy của bạn. Bạn chịu trách nhiệm tuân theo pháp luật và quy định tại địa phương khi sử dụng.

## Cách hoạt động

Nhà mạng chặn theo tên miền bằng cách "đọc" tên trang trong gói bắt tay của kết nối mã hóa (TLS). AccessFix làm ba việc:

1. **Hỏi địa chỉ IP của trang qua đường mã hóa** (DNS-over-HTTPS tới Cloudflare và Google) để tránh bị chỉ dẫn sai, rồi thử lần lượt từng IP cho tới khi nối được.
2. **Chỉ với các trang trong danh sách**, gói bắt tay được **chẻ thành nhiều mảnh** gửi riêng nhau, để bộ lọc không ghép được tên trang. Mọi trang và ứng dụng khác đi thẳng, không bị ảnh hưởng.
3. Trên **Android**, ứng dụng mượn chế độ VPN của hệ thống để bắt lưu lượng và xử lý tại máy. Nó không mã hóa, không đổi IP, không gửi dữ liệu đi đâu.

## Windows

### Cách sử dụng

1. Mở **`AccessFix.exe`**.
2. Công tắc lớn **TẮT VƯỢT CHẶN / BẮT VƯỢT CHẶN** để bật hoặc tắt bất cứ lúc nào.
3. Thêm trang mới: gõ tên miền (`reddit.com`) hoặc dán nguyên đường link, rồi bấm **+ Thêm tên miền** (hoặc nhấn `Enter`). Có nút thêm nhanh cho LinkedIn, Quora, Medium, Reddit, BBC, Telegram, Discord.
4. Nút **Kiểm tra vượt chặn** đo thử từng trang ngay trên bảng.
5. Khi đang dùng, giữ ứng dụng chạy hoặc bấm **Ẩn xuống khay**.

Cài đặt mạng của trình duyệt tự trở về mặc định khi bạn bấm **Tắt**, khi thoát ứng dụng hoặc khi tắt máy. Không cần quyền Administrator, không đổi DNS của máy.

Tham số dòng lệnh:

- `AccessFix.exe --minimized` — khởi động ẩn dưới khay và bật vượt chặn ngay.
- `AccessFix.exe --reset` — khôi phục cài đặt proxy của Windows về mặc định rồi thoát.

### Biên dịch

Nhấp đúp **`build.bat`** (dùng trình biên dịch C# có sẵn trên Windows 10/11), hoặc dùng .NET SDK:

```powershell
dotnet build src/AccessFix.csproj -c Release
```

## Android

### Cài đặt

Tải `AccessFix-Android.apk` trong [Releases](https://github.com/tam1012/AccessFix-Custom/releases), mở file để cài. Android có thể hỏi cho phép cài từ nguồn không rõ: chọn cho phép.

### Cách sử dụng

1. Nếu đang chạy một ứng dụng VPN khác, hãy tắt nó: Android chỉ cho một ứng dụng dùng chỗ VPN tại một thời điểm.
2. Mở **AccessFix**, gạt công tắc **Bật vượt chặn**, đồng ý hộp hỏi quyền kết nối VPN. Thanh trạng thái sẽ hiện biểu tượng VPN.
3. Mở trình duyệt và vào trang bị chặn. Chỉ các trang trong danh sách mới đi qua bộ chẻ gói; mọi thứ khác đi thẳng.
4. **Ứng dụng đi thẳng (ngân hàng…)**: chọn các ứng dụng không muốn đưa qua AccessFix. Tắt rồi bật lại AccessFix để áp dụng.
5. Nút **Kiểm tra** cạnh mỗi trang báo "Vượt chặn OK" kèm thời gian nếu đường đi qua được.

Dùng xong chỉ cần gạt công tắc tắt: ứng dụng dừng hẳn và hệ thống trở về như cũ.

Chế độ chẻ gói: để **chế độ 3** (mặc định). Nếu một trang không vào được, thử chế độ 2 hoặc 4 rồi bấm **Kiểm tra** lại.

Gói "nhanh" của trình duyệt (QUIC, UDP cổng 443) bị chặn khi AccessFix đang bật để trình duyệt dùng đường TCP, nơi bộ chẻ gói phát huy tác dụng. Vì vậy một số ứng dụng có thể chậm hơn ở lần kết nối đầu tiên.

### Biên dịch

- **Android Studio:** mở thư mục `android`, chọn *Build > Build APK(s)*. Bản này được ký tạm bằng khoá debug, cài được nhưng không phải bản phát hành.
- **Dòng lệnh:** cần JDK 17+, Android SDK (bao gồm NDK 28.2.13676358) và Gradle 9.6+:

  ```bash
  cd android
  gradle assembleRelease
  ```

- **Trên Windows:** nhấp đúp `android\build.bat` nếu đã có thư mục `toolchain\` (JDK, Android SDK và Gradle) nằm cạnh file đó. Kết quả ở `android\dist\AccessFix-Android.apk`.
- **Ký bằng khoá riêng:** tạo file `android\keystore\keystore.properties` với các khoá `storeFile`, `storePassword`, `keyAlias`, `keyPassword`. Khi có file này, bản phát hành sẽ được ký bằng khoá của bạn.

## Cấu trúc thư mục

```
AccessFix.exe            Ứng dụng Windows (chạy ngay, không cần cài)
build.bat                Biên dịch lại bản Windows
src/                     Mã nguồn Windows (C#)
android/                 Ứng dụng Android
  app/                   Mã nguồn Java, tài nguyên giao diện và thư viện native
  build.bat              Biên dịch bản Android
  tools/selftest/        Công cụ thử lõi xử lý ngay trên máy tính
```

## Giấy phép và ghi nhận

- Mã nguồn AccessFix phát hành theo giấy phép [MIT](LICENSE).
- Bản Android dùng thư viện [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel) (v2.20.0) và các thư viện đi kèm, giấy phép MIT.
