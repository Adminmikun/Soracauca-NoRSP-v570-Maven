# Soracauca v5.0.0 — Plugin Câu Cá Cross-Play Java & Bedrock (SoraMC)

Soracauca v5.0.0 là hệ thống câu cá sinh tồn & săn thủy quái toàn diện cho **Leaf 26.2 / Paper 1.21.4–26.2** (Java 21–25), tương thích **Java + Bedrock (Geyser v2) + PojavLauncher**, tích hợp **Vault Economy** (trần bán 500.000$/con) và an toàn với **Vulcan Anti-Cheat**.

## Tính năng nổi bật v5.0.0
- **15 bậc cần câu chế tạo trực tiếp (3×3)** trong `/ca` (không yêu cầu cần cũ): từ Cần Gỗ đến 4 cần chuyên biệt mới (**Cần Hải Triều**, **Cần Hỏa Long**, **Cần Tinh Vân**, **Cần Vạn Ngư Thần Khí**) sử dụng nguyên liệu hiếm (Đinh Ba, Đầu Rồng, Sao Nether) và 5 vật phẩm rơi từ Boss (**Răng Thủy Quái**, **Vây Cổ Đại**, **Ngọc Hải Thần**, **Lõi Hỏa Ngục**, **Tinh Thể Hư Không**).
- **58 loài cá, thủy quái & Tam Đại Thần** trên 3 chiều không gian (Overworld, Nether Lava, The End Void), hỗ trợ **4 dạng Đột Biến** (Hoàng Kim, Cổ Đại, Bạch Tạng, Nguyền Rủa), cơ chế **Boss 3 Pha**, và **7 kỹ năng quái mới** (`LIGHTNING_ARC`, `WHIRLPOOL_DRAG`, `INK_BLIND`, `FROST_BIND`, `FLAME_SCORCH`, `LIFE_SIPHON`, `COUNTER_STANCE`).
- **Mồi vật lý không cần Offhand (Java & Bedrock giống hệt nhau)**: 5 loại mồi chế tạo 3×3 hoặc mua trực tiếp trong `/banca` (giá từ **500.000$ đến 2.000.000$**). Tự động dùng mồi xịn nhất trong túi đồ (ưu tiên hotbar trước); không có mồi vẫn câu bình thường.
- **Thả Thính (Chumming)**: Ném **3 stack (192 vật phẩm)** thịt sống xuống hồ để kích hoạt Vùng Thả Thính 4 phút, tăng mạnh tỉ lệ Đột Biến & Boss.
- **Cá Lớn Nuốt Cá Bé (Predator Ambush)**: Khi đang kéo cá gần xong (65%–94%), thủy quái lớn hơn trong cùng thế giới có thể lao tới nuốt chửng con cá cũ và buộc bạn kéo tiếp con mới.
- **Giới hạn dây cước (30–50 block, mặc định 42 block)**: Vượt 85% cảnh báo đỏ + âm thanh dây căng; vượt 100% đứt dây mất cá ngay lập tức.
- **Nhả cần 5 giây ẩn để ăn thức ăn**: Đổi ô hotbar trong trận có 5 giây ân hạn ẩn (không hiển thị đồng hồ) để ăn thức ăn; quá 5 giây sẽ kích hoạt phạt bỏ cuộc (kéo về phía cá/nước/lava/void và có tỉ lệ mất cần hoặc hư nặng).
- **Sổ Tay Cá phân trang (58 loài) & Cửa Hàng Mồi tích hợp ngay trong `/banca`** + hệ thống **Danh Hiệu Ngư Thủ (Tags)** qua PlaceholderAPI (`%soracauca_tag%`, `%soracauca_discovered%`, `%soracauca_boss_kills%`).

## Lệnh chính
- `/ca` (`/soracauca`): Mở Menu chính (Sổ Tay Cá phân trang, Công Thức 15 Cần, Kỹ Năng).
- `/banca`: Bán cá (trần 500.000$/con), mở Sổ Tay Cá và mua & xem công thức 5 loại Mồi Câu vật lý (500k–2M$).
- `/datenca <tên>`: Đổi tên cá đang cầm.
- `/khoeca`: Khoe cá lên chat toàn server.
- **Lệnh Admin (`soracauca.admin`)**: `/ca giverod <player> <loại_cần> [sl]`, `/ca givebait <player> <loại_mồi|all> [sl]`, `/ca givedrop <player> <vật_phẩm|all> [sl]`, `/ca giveall <player>`, `/ca givefish <player> <loài|random> [kg]`, `/ca event <start|stop|info|tp>`, `/ca reload`.

## Build từ mã nguồn (Maven)
```bash
mvn clean package
```
File JAR đầu ra nằm tại `target/Soracauca-NoRSP-5.0.0.jar` (hoặc `target/Soracauca-RSP-5.0.0.jar` ở bản có Resource Pack).
