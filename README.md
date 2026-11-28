# Open-AutoGLM-App

<p align="center">
  <img src="docs/logo.png" alt="Logo Open-AutoGLM" width="120">
</p>

<p align="center">
  <strong>Trợ lý tự động hóa Android thử nghiệm, được hỗ trợ bởi các mô hình ngôn ngữ thị giác.</strong>
</p>

<p align="center">
  <a href="#tính-năng">Tính năng</a> •
  <a href="#bắt-đầu-nhanh">Bắt đầu nhanh</a> •
  <a href="#cách-dùng">Cách dùng</a> •
  <a href="#kiến-trúc">Kiến trúc</a> •
  <a href="#phát-triển">Phát triển</a>
</p>

---

## Tổng quan

Open-AutoGLM-App là dự án tự động hóa Android mã nguồn mở, khám phá cách các mô hình ngôn ngữ thị giác (VLM) có thể hiểu màn hình điện thoại và thực hiện tác vụ của người dùng thông qua Accessibility hoặc các thao tác dựa trên Shizuku.

Dự án tập trung vào quy trình ưu tiên chạy ngay trên thiết bị:

1. Người dùng mô tả tác vụ bằng ngôn ngữ tự nhiên.
2. Ứng dụng chụp màn hình hiện tại.
3. Mô hình VLM phân tích màn hình và trả về các hành động có cấu trúc.
4. Lớp thực thi trên Android thực hiện các thao tác như chạm, vuốt, nhập văn bản, mở ứng dụng, quay lại, về màn hình chính, hoàn tất hoặc hỏi người dùng.
5. Vòng lặp tiếp tục cho đến khi hoàn thành tác vụ hoặc cần người dùng can thiệp.

Ví dụ tác vụ:

- "Mở WeChat và gửi tin nhắn cho Zhang San."
- "Tìm tai nghe Bluetooth và sắp xếp theo doanh số."
- "Mở Cài đặt và tăng độ sáng màn hình."

> Dự án này mang tính thử nghiệm. Tự động hóa giao diện có thể thất bại trên các ứng dụng không được hỗ trợ, bố cục không ổn định, lỗi mô hình, vấn đề quyền hoặc hành vi riêng của từng thiết bị. Hãy kiểm tra từng hành động trước khi dùng cho tác vụ nhạy cảm.

## Trạng thái dự án

Dự án vẫn ở giai đoạn thử nghiệm ban đầu. Phù hợp để học tập, tạo mẫu thử và khám phá tự động hóa AI trên di động, nhưng không nên coi là hệ thống tự động hóa sẵn sàng cho sản xuất.

Các hướng phát triển hiện tại:

- Hiểu màn hình dựa trên VLM
- Định vị giao diện bằng Set-of-Marks
- Thực thi qua Android Accessibility Service và Shizuku
- Cấu hình nhiều nhà cung cấp mô hình
- Lệnh debug dạng script
- Thử nghiệm nhập/xuất danh sách tác vụ
- Cầu nối frontend/native cho giao diện Android lai

## Tính năng

### Tự động hóa cốt lõi

- **Thực hiện tác vụ bằng ngôn ngữ tự nhiên**: mô tả tác vụ và để ứng dụng lên kế hoạch, thực hiện từng bước.
- **Hỗ trợ mô hình ngôn ngữ thị giác**: kết nối với OpenAI, Claude, Gemini hoặc các nhà cung cấp tương thích OpenAI.
- **Set-of-Marks (SoM)**: phủ các số đánh dấu lên phần tử tương tác trên màn hình để mô hình tham chiếu theo ID thay vì ước tọa độ thô.
- **Nhiều chế độ thực thi**: dùng Android Accessibility Service hoặc Shizuku/ADB tùy cấu hình thiết bị.
- **Vòng lặp hành động**: liên tục quan sát màn hình, hỏi mô hình hành động tiếp theo, thực hiện rồi tiếp tục.
- **Điều khiển thủ công**: tạm dừng, tiếp tục, dừng hoặc debug tự động hóa bất kỳ lúc nào.
- **Nhật ký chi tiết**: xem phản hồi của mô hình, hành động đã thực hiện và tiến độ tác vụ.

### Giao diện người dùng

- **Giao diện Android lai**: lớp native Kotlin kết hợp frontend Vue 3.
- **Chế độ tối**: theo chủ đề của hệ thống.
- **Cửa sổ nổi**: xem nhật ký hoặc trạng thái tác vụ trong khi tự động hóa chạy.
- **Quản lý danh sách tác vụ**: tạo, nhập, xuất và chạy các chuỗi lệnh dạng script.
- **Khối lặp lại**: hỗ trợ thử nghiệm các khối lệnh lặp trong script tác vụ.

### Hành vi hướng đến an toàn

- **Thiết kế ưu tiên cục bộ**: ứng dụng chạy trên thiết bị, chỉ gửi yêu cầu tới nhà cung cấp mô hình đã cấu hình.
- **Nhận biết quyền**: tự động hóa cần quyền Accessibility, Shizuku hoặc các quyền Android liên quan.
- **Điều khiển dừng**: người dùng có thể dừng tác vụ khi hành vi không như mong đợi.
- **Cảnh báo tác vụ nhạy cảm**: không dùng ứng dụng cho thanh toán, thao tác không thể đảo ngược, xử lý dữ liệu riêng tư hoặc hành động vi phạm quy định của ứng dụng/nền tảng.

## Set-of-Marks (SoM)

Set-of-Marks là một trong các kỹ thuật định vị giao diện cốt lõi của dự án. Trước khi gửi ảnh chụp màn hình cho mô hình, ứng dụng đặt các nhãn số lên các phần tử tương tác được phát hiện.

Thay vì yêu cầu mô hình ước tọa độ pixel chính xác, mô hình có thể trả về hành động như:

```text
Tap mark 5
```

Sau đó ứng dụng ánh xạ nhãn `5` tới phần tử giao diện đã phát hiện và thực hiện cú chạm tại vị trí tương ứng.

### Vì sao SoM hữu ích

| Cách tiếp cận | Mô tả | Hạn chế |
| --- | --- | --- |
| Tọa độ thô | Mô hình ước vị trí pixel như `(540, 1280)` | Nhạy với kích thước màn hình, tỉ lệ, thay đổi bố cục và độ chính xác của mô hình |
| Set-of-Marks | Mô hình chọn một nhãn số nhìn thấy được | Dễ kiểm tra, debug và khớp với phần tử giao diện |

SoM cải thiện việc nhắm đúng phần tử và giúp truy vết quyết định của mô hình, nhưng không đảm bảo luôn đúng. Phát hiện nhãn, trích xuất cây giao diện, chụp màn hình và cách mô hình hiểu kết quả đều có thể thất bại.

### Luồng triển khai

1. Đọc cây giao diện hiện tại qua Accessibility Service hoặc thực thi hỗ trợ bởi Shizuku.
2. Phát hiện phần tử có thể chạm hoặc có thể tác động.
3. Vẽ các nhãn số lên ảnh chụp màn hình.
4. Gửi ảnh đã đánh dấu cùng ngữ cảnh tác vụ cho mô hình.
5. Phân tích hành động có cấu trúc do mô hình trả về.
6. Ánh xạ ID nhãn đã chọn tới vị trí phần tử.
7. Thực hiện hành động trên thiết bị Android.

## Tính năng thử nghiệm

Các tính năng sau mang tính thử nghiệm và có thể thay đổi thường xuyên.

### Quản lý danh sách tác vụ

Danh sách tác vụ cho phép tạo và chạy các chuỗi lệnh dạng script.

Các luồng được hỗ trợ:

- Tạo danh sách tác vụ trong trình soạn thảo trực quan.
- Nhập lệnh từ lịch sử trò chuyện.
- Nhập tệp `.txt` chứa chuỗi lệnh.
- Xuất danh sách tác vụ để sao lưu hoặc chia sẻ.

### Khối lặp lại

Script tác vụ có thể chứa các khối lệnh lặp lại:

```text
#repeat_start
#tap 500,800
#wait 1000
#repeat_end 10
```

Trình soạn thảo hiển thị vùng lặp lại với nhóm thị giác và thụt lề để dễ đọc các khối lệnh.

## Bắt đầu nhanh

### Lưu ý cho Android 10

Android 10 (API 29) không có `AccessibilityService.takeScreenshot()`. Trên Android 10, ứng dụng sẽ yêu cầu quyền **MediaProjection** ở tác vụ đầu tiên, sau đó chụp khung hình bằng `VirtualDisplay` + `ImageReader`. Một foreground service kiểu `mediaProjection` sẽ được khởi động tự động (bắt buộc từ Android 10). Không cần PC, ADB, Shizuku hay root để chụp màn hình và thực hiện thao tác ở chế độ Accessibility.

Frontend Vue được build cố ý ở mức Chrome 74 / WebView cũ dưới dạng script thường, để load được từ `file:///android_asset` trên các thiết bị Android 10 chưa cập nhật WebView. Endpoint mô hình dạng `http://` tùy biến cũng được phép thông qua `network_security_config.xml`.

### Yêu cầu

- Android 7.0 trở lên
- Khóa API của ít nhất một nhà cung cấp mô hình được hỗ trợ
- Quyền Accessibility Service, hoặc Shizuku được cấu hình trên thiết bị
- Quyền cửa sổ nổi nếu bạn muốn dùng giao diện nổi
- Mô hình VLM hiểu được ảnh chụp màn hình và tuân theo prompt hành động có cấu trúc

### Cài đặt

1. Tải APK mới nhất từ trang [Releases](https://github.com/Quan3s/Open-AutoGLM-App-Android10-VN/releases).
2. Cài APK trên thiết bị Android.
3. Bật quyền thực thi cần thiết:
   - Android Accessibility Service, hoặc
   - Thực thi dựa trên Shizuku.
4. Mở ứng dụng và cấu hình nhà cung cấp mô hình:
   - Khóa API
   - URL cơ sở
   - Tên mô hình
   - Loại nhà cung cấp
5. Nhập tác vụ và bắt đầu thực thi.

## Cách dùng

### Nhà cung cấp mô hình được hỗ trợ

| Nhà cung cấp | Mô hình ví dụ | Ghi chú |
| --- | --- | --- |
| OpenAI | `gpt-4o`, `gpt-4o-mini` hoặc các mô hình VLM mới hơn | API chính thức hoặc endpoint tương thích |
| Claude | Các mô hình Claude hỗ trợ thị giác | API Anthropic hoặc gateway tương thích |
| Gemini | Các mô hình Gemini hỗ trợ thị giác | Google AI Studio hoặc endpoint tương thích |
| Khác | Bất kỳ VLM nào có API tương thích OpenAI | Cần hành vi request/response tương thích |

Chất lượng tự động hóa thực tế phụ thuộc nhiều vào khả năng hiểu thị giác, tuân theo hướng dẫn và trả về hành động hợp lệ của mô hình được chọn.

### Lệnh debug

Các lệnh bắt đầu bằng `#` có thể dùng để kiểm tra trực tiếp thao tác cấp thấp:

```text
#tap 500,800
#swipe 500,1500,500,500
#type hello world
#enter
#back
#home
#launch Chrome
#screenshot
```

### Lệnh launch

`#launch` mặc định dùng đối khớp nghiêm ngặt:

- Ưu tiên tên ứng dụng chính xác.
- Hỗ trợ tên package, ví dụ `#launch com.android.chrome`.
- Nếu không tìm thấy kết quả khớp chính xác, ứng dụng có thể hiển thị các tên tương tự để bạn chọn thủ công.

## Kiến trúc

```text
Open-AutoGLM-App/
├── app/                          # Module Android
│   ├── src/main/java/com/autoglm/app/
│   │   ├── MainActivity.kt        # Container WebView lai
│   │   ├── core/
│   │   │   ├── AIClient.kt        # Client API AI đa nhà cung cấp
│   │   │   ├── TaskExecutor.kt    # Công cụ thực thi tác vụ
│   │   │   └── Action.kt          # Định nghĩa hành động
│   │   ├── service/
│   │   │   └── AutoGLMAccessibilityService.kt
│   │   └── ui/
│   │       └── WebAppInterface.kt # Cầu nối JavaScript-Kotlin
│   └── src/main/res/
├── frontend/                     # Frontend Vue 3
│   ├── src/
│   │   ├── App.vue
│   │   └── Bridge.ts
│   └── ...
└── docs/                         # Tài liệu và hình ảnh
```

### Luồng cốt lõi

```mermaid
graph TD
    A[Người dùng nhập tác vụ] --> B[Chụp màn hình]
    B --> C[Tạo ảnh đã đánh dấu và ngữ cảnh]
    C --> D[Gửi yêu cầu tới VLM]
    D --> E{Mô hình trả về hành động}
    E -->|Chạm / Vuốt / Nhập| F[Thực hiện thao tác giao diện]
    E -->|Mở ứng dụng| G[Mở ứng dụng đích]
    E -->|Quay lại / Về nhà| H[Điều hướng hệ thống]
    E -->|Hỏi người dùng| I[Yêu cầu can thiệp]
    E -->|Hoàn tất| J[Đã hoàn thành tác vụ]
    F --> B
    G --> B
    H --> B
    I --> B
```

## Phát triển

### Build từ mã nguồn

```bash
git clone https://github.com/Quan3s/Open-AutoGLM-App-Android10-VN.git
cd Open-AutoGLM-App-Android10-VN

cd frontend
npm install
npm run build
cd ..

./gradlew assembleDebug
```

APK debug sẽ được tạo tại:

```text
app/build/outputs/apk/debug/app-debug.apk
```

### Công nghệ sử dụng

Android:

- Kotlin
- Kotlin Coroutines
- OkHttp
- Gson
- AndroidX
- Accessibility Service
- Tích hợp Shizuku
- MediaProjection (Android 10)

Frontend:

- Vue 3
- TypeScript
- Vite
- Tailwind CSS

### Thêm nhà cung cấp mô hình mới

1. Thêm mục nhà cung cấp trong `AIClient.kt`.
2. Triển khai tạo request cho nhà cung cấp đó.
3. Triển khai phân tích response.
4. Kiểm tra với các tác vụ dựa trên ảnh chụp màn hình.
5. Ghi chú các hạn chế riêng của nhà cung cấp.

## Đóng góp

Rất hoan nghênh issue và pull request.

Các hướng đóng góp phù hợp:

- Báo cáo tương thích trên các thiết bị
- Cải thiện độ tin cậy của tự động hóa giao diện
- Kiểm tra hành động an toàn hơn
- Cải thiện template prompt
- Tương thích nhà cung cấp mô hình
- Cải thiện tài liệu
- Test case cho việc phân tích và thực thi lệnh

Trước khi mở pull request, hãy đảm bảo thay đổi tập trung và giải thích cách bạn đã kiểm tra.

## Giấy phép

Dự án được phát hành theo [Apache License 2.0](LICENSE).

## Lời cảm ơn

Dự án lấy cảm hứng và tham khảo ý tưởng từ các dự án mã nguồn mở sau:

- [AutoGLM](https://github.com/zai-org/Open-AutoGLM)
- [Open-AutoGLM-Hybrid](https://github.com/xietao778899-rgb/Open-AutoGLM-Hybrid)

Cảm ơn cộng đồng mã nguồn mở đã giúp nghiên cứu và thử nghiệm tự động hóa AI trên di động dễ dàng hơn.

## Miễn trừ trách nhiệm

Dự án này được cung cấp cho mục đích học tập, thử nghiệm cá nhân và nghiên cứu mã nguồn mở.

Không sử dụng cho:

- Hoạt động bất hợp pháp
- Vi phạm quy định của ứng dụng hoặc nền tảng
- Vượt qua kiểm soát bảo mật
- Thanh toán hoặc giao dịch không thể đảo ngược
- Thao tác với dữ liệu riêng tư nhạy cảm khi không có giám sát

Bạn chịu trách nhiệm với các tác vụ mình chạy và hậu quả của việc sử dụng công cụ này.

---

<p align="center">
  Made with ❤️ by the Open-AutoGLM community
</p>
