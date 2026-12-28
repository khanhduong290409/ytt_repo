# YouTube Video Finder - Java 21

Backend Spring Boot + Playwright Java thực hiện:
1. Nhận URL YouTube.
2. Trích xuất Video ID.
3. Lấy tiêu đề qua YouTube oEmbed.
4. Mở YouTube bằng Chromium headless.
5. Tìm kiếm tiêu đề.
6. Kiểm tra tối đa 20 kết quả và đối chiếu Video ID.
7. Click đúng kết quả, xác nhận URL watch và trả JSON.

## Yêu cầu

- JDK 21
- Maven 3.9+
- VS Code
- Extension Pack for Java (Microsoft)
- Docker Desktop (nếu muốn test Docker local)

## Chạy local trên Windows bằng VS Code

Mở thư mục project trong VS Code, sau đó mở Terminal PowerShell tại thư mục gốc.

Kiểm tra:
```powershell
java -version
mvn -version
```

Java phải là 21.

Cài Chromium cho Playwright:
```powershell
mvn exec:java -Dexec.mainClass=com.microsoft.playwright.CLI "-Dexec.args=install chromium"
```

Nếu Playwright báo thiếu thư viện trên Windows, thử chạy lại lệnh cài browser sau khi cập nhật Playwright dependency.

Chạy test:
```powershell
mvn clean test
```

Chạy backend:
```powershell
mvn spring-boot:run
```

API chạy tại:
- http://localhost:8080
- Swagger: http://localhost:8080/swagger-ui.html
- Health: http://localhost:8080/health

## Test API

Mở Swagger UI:
`http://localhost:8080/swagger-ui.html`

Chọn `POST /api/youtube/verify` → Try it out → nhập:
```json
{
  "url": "https://www.youtube.com/watch?v=VIDEO_ID"
}
```

Thay VIDEO_ID bằng ID của một video công khai có thể truy cập.

PowerShell cũng có thể test:
```powershell
$body = @{
  url = "https://www.youtube.com/watch?v=VIDEO_ID"
} | ConvertTo-Json

Invoke-RestMethod `
  -Uri "http://localhost:8080/api/youtube/verify" `
  -Method Post `
  -ContentType "application/json" `
  -Body $body
```

Ví dụ response:
```json
{
  "success": true,
  "videoId": "VIDEO_ID",
  "title": "Video title",
  "originalUrl": "https://www.youtube.com/watch?v=VIDEO_ID",
  "searchCompleted": true,
  "videoFound": true,
  "videoAccessed": true,
  "accessedUrl": "https://www.youtube.com/watch?v=VIDEO_ID",
  "browserPageTitle": "Video title - YouTube",
  "searchResultsChecked": 12,
  "message": "Đã tìm thấy đúng video và truy cập trang video thành công."
}
```
Response trên chỉ minh họa cấu trúc; số kết quả và nội dung thực tế phụ thuộc YouTube.

## Test Docker local

Build:
```powershell
docker build -t youtube-video-finder-java .
```

Run:
```powershell
docker run --rm -p 8080:8080 youtube-video-finder-java
```

Mở Swagger:
`http://localhost:8080/swagger-ui.html`

## Deploy Render bằng Docker

1. Tạo GitHub repository mới.
2. Push toàn bộ source code lên GitHub, gồm Dockerfile và render.yaml ở thư mục gốc.
3. Đăng nhập Render.
4. Chọn New → Blueprint.
5. Kết nối GitHub repository.
6. Render đọc render.yaml và tạo Docker Web Service.
7. Chờ build/deploy xong.
8. Mở `https://YOUR-SERVICE.onrender.com/health`.
9. Mở `https://YOUR-SERVICE.onrender.com/swagger-ui.html` để test API.

Nếu tạo Docker Web Service thủ công:
- Runtime: Docker
- Dockerfile path: `./Dockerfile`
- Docker context: `.`
- Health check path: `/health`

## Cấu hình CORS

Mặc định cho phép:
- http://localhost:3000
- http://localhost:5173

Khi có frontend production, tạo environment variable trên Render:
`FRONTEND_ORIGINS=https://your-frontend-domain.com`

Có thể thêm nhiều origin, phân tách bằng dấu phẩy.

## Giới hạn và lưu ý

- Chỉ video công khai, truy cập được mà không cần đăng nhập mới có khả năng chạy thành công.
- oEmbed không trả metadata cho một số video riêng tư, bị xóa hoặc bị hạn chế.
- YouTube có thể thay đổi HTML/selector, hiển thị consent/CAPTCHA hoặc giới hạn truy cập.
- Chỉ kiểm tra tối đa 20 kết quả đầu tiên. Nếu video không xuất hiện trong danh sách này, API trả `videoFound=false`.
- `videoAccessed=true` chỉ xác nhận browser đã điều hướng tới URL watch có đúng Video ID; không có nghĩa video đã phát hết hoặc đã ghi nhận lượt xem.
- Render Free có thể thiếu RAM/CPU hoặc sleep khi không có request. Chromium có thể không ổn định trên instance nhỏ; nếu gặp browser crash/OOM, nâng cấp instance.
- Endpoint hiện xử lý đồng bộ. Với xử lý video dài hoặc nhiều request đồng thời, nên chuyển sang job queue và trả job ID.
- Không dùng backend để vượt CAPTCHA, giới hạn truy cập hoặc kiểm soát truy cập của YouTube.
- CORS mặc định chỉ phù hợp local development; hãy cấu hình domain frontend thật trước khi public API.
