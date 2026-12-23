# WIKI — Soracauca v1.1.0

## 1. Lệnh Người Chơi
| Lệnh | Quyền | Mô tả |
| :--- | :--- | :--- |
| `/ca` hoặc `/ca menu` | Mặc định | Mở GUI Menu trung tâm (Công thức, Sổ tay cá, Hướng dẫn, Điếu Pháp, Bán cá, Event) |
| `/ca recipe` | Mặc định | Mở GUI xem trực quan lưới 3x3 công thức 6 bậc cần câu (Gỗ → Netherite) |
| `/ca fish` | Mặc định | Mở Sổ Tay Loài Cá & Biome (cân nặng, kích thước, giá bán, buff nướng) |
| `/ca guide` | Mặc định | In hướng dẫn đầy đủ cách câu, đấu cá, né cắn & thoát dìm oxy lên chat |
| `/ca skill` | Mặc định | Mở GUI chọn 1 trong 3 Chiêu Thức Điếu Pháp (nhấn `Shift` khi đấu cá) |
| `/ca view` | Mặc định | Bật/tắt hiện cá phóng to ở góc nhìn bản thân (người khác vẫn thấy) |
| `/ca stats` | Mặc định | Xem tổng số cân & kỷ lục cá nặng nhất |
| `/ca event info` | Mặc định | Xem trạng thái & tọa độ Event Cá Khủng hiện tại |
| `/banca` | Mặc định | Mở chợ bán cá 54 ô (2.000$ → 2.000.000$) |
| `/khoeca` | Mặc định | Khoe con cá đang cầm lên kênh chat toàn server |
| `/datenca <tên\|reset>` | Mặc định | Đổi tên hoặc khôi phục tên gốc của cá |

## 2. Lệnh Admin (`soracauca.admin`)
| Lệnh | Mô tả |
| :--- | :--- |
| `/ca admin` | Xem danh sách đầy đủ lệnh Admin |
| `/ca giverod <player> <wood\|stone\|iron\|gold\|diamond\|netherite> [sl]` | Trao cần câu bất kỳ bậc nào |
| `/ca giveall <player>` | Trao trọn bộ 6 bậc cần câu cho người chơi |
| `/ca givefish <player> <loài\|random> [kg] [cooked:true\|false]` | Tạo nhanh cá test (VD: `/ca givefish Admin nether_star_leviathan 50000`) |
| `/ca event start [ocean\|nether\|here]` | Kích hoạt Event Cá Khủng ngay (ngẫu nhiên / biển / nether / tại chỗ đứng) |
| `/ca event stop` | Dừng Event hiện tại |
| `/ca event tp` | Dịch chuyển thẳng tới tâm Event Cá Khủng |
| `/ca reload` | Tải lại toàn bộ file YAML & mở khóa lại công thức |
