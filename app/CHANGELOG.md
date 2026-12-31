# Catatan Perubahan — GoldNote XAU

## Status Kelayakan Live
**`BELUM LAYAK LIVE`** (untuk penggunaan akun riil). Gunakan hanya untuk riset, paper trading, dan forward test demo sampai seluruh syarat wajib terpenuhi.

---

## v4.7 (`versionCode = 17`) — 2026-12-29
Hasil audit & penguatan menyeluruh **FASE 0–8** (unit test: **47 suite, 269 tes lulus, 0 gagal**):

### Perbaikan Utama
- **FASE 1–4 (Data, Sinyal, Risiko):**
  - Penutupan candle strictly 100% (`closedBarsOnly`), perhitungan spread pada lot & preview, perbaikan replay `SignalAutoResolver` untuk mencegah BE palsu.
  - Kalender berita kosong/gagal/basi (`> 6 jam` atau ganti minggu) berstatus `TIDAK DIKETAHUI` dan memblokir entry; jendela berita tunggal mencakup seluruh event.
  - Penanganan data basi, lonjakan harga, candle hilang/ganda, clock drift, dan batas rugi/HALT persisten.
  - `StratStructEngine.computeIchimoku`: awan Senkou A/B digeser 26 bar ke belakang secara baku saat bar ≥ 52 (tanpa awan semu saat < 52).
  - `ApexQuantEngine`: menghapus `r2Bonus` ganda di luar bobot pilar 3.
  - Menyeragamkan seluruh label skor mesin/konfluensi/checklist (`BasisCalibrator`, `DualEngineConfluence`, `StratStructEngine`, `PulseVolEngine`, `SpectraQuantEngine`, `ChronoFixEngine`, `LiveConfluenceCard`) agar tidak memakai `%`.
- **FASE 5 (Backtest & Validasi):**
  - Perbaikan dan pengujian suite backtest, parity, dan parameter biaya/swap (`Fase5BacktestAuditTest`).
  - Guard `inputsAlreadyNet` di `ZfCoreEngine.runMonteCarloSimulation` dan `empiricalAlreadyNet` di Aurum `MonteCarloSimulator` untuk mencegah pemotongan biaya 2×/3× atas data *net* (`LiveReadinessSweepTest`).
- **FASE 6 (Keamanan, Background, Cloud & AI):**
  - Penguatan pengujian keamanan dan sanitasi (`Fase6SecurityAndCloudAuditTest`).
- **FASE 7 (Aurum Lab & UI Safety):**
  - Guard fail-closed terhadap `NaN`/`Infinity` dan batas ≤ 0 pada `KillSwitchEvaluator.evaluate`, `GrowthLoopEngine.evaluate`, `PositionRiskCalculator.calculate`, `MonteCarloSimulator.run`, dan `ContextualLearningEngine.realizedRFor` (`Fase7AurumAndUiAuditTest`).
  - Strip baca-saja **`HAKIM (Bayangan)`** ditambahkan di `LiveConfluenceCard` tanpa memengaruhi alert live.
  - Validasi inline ekuitas `< $10` di `RiskCalculatorTab`, label `Avg R bruto` & teks dinamis CSV/buffer di `CalculatorScreen`, pesan blokir kalender kosong di `ControlScreen`, dan penyelarasan disclaimer `HomeScreen`.
- **FASE 8 (Rilis & Penguatan):**
  - Kenaikan `versionCode` dari `16` ke `17` dan `versionName` dari `"4.6"` ke `"4.7"` (disinkronkan dengan `User-Agent` di `FreeMarketClient.kt` dan badge di `BlueprintSheet.kt`).
  - `signingConfigs` (`release` dan `debugConfig`) tetap tidak diubah.
  - Implementasi penyaring **`HakimShadowFilter`** (mode bayangan default; tidak mengubah sinyal live): 1 suara per `StrategyFamily`, tolak bila `biaya/SL > 0,15` (sweep `0,10`/`0,15`/`0,20` pada biaya `1×` & `2×`), filter rezim dari candle tertutup, ciutkan expectancy `n/(n+50)`, output `TUNGGU` dengan alasan, dan gerbang aktivasi OOS ≥ 200 transaksi (`HakimShadowFilterTest`).
  - Penguatan `.github/workflows/build-personal-release.yml`: `unit-tests` otomatis pada `push`/`pull_request` (`main`, `audit-live`) dengan cek `platforms;android-37` dan wajib lulus sebelum `build-release`; build rilis gagal-aman (`exit 1`) bila secret keystore tetap belum diset kecuali `allow_ephemeral_keystore=true`.

### Hambatan Eksternal / Wajib Sebelum Live (Alasan `BELUM LAYAK LIVE`)
1. **Data out-of-sample 2023–2025:** Belum tersedia CSV OHLC XAUUSD spot broker asli untuk verifikasi ≥ 200 transaksi, expectancy bersih positif, dan PF > 1,2 pada biaya 2× (maupun membuktikan `HakimShadowFilter` unggul sebelum diaktifkan).
2. **Forward test demo 8 minggu:** Belum dijalankan.
3. **Build release bertanda tangan & uji HP asli:** `assembleRelease` lokal terkena timeout container 6 menit dan belum ada `my-upload-key.jks` maupun emulator/HP asli (harus diverifikasi di GitHub Actions dengan secret keystore tetap + perangkat Android nyata).
4. **Konfigurasi cloud (`app/google-services.json` & `firestore.rules`):** `google-services.json` tidak ada di repo (build memakai strategi `WARN`), dan pengetatan/deploy `firestore.rules` perlu diuji di Firebase Emulator sebelum produksi.

---

## Prosedur Rollback (Jika Rilis Bermasalah)
1. **Hentikan sinyal live / aktifkan HALT darurat** di tab *Kontrol* → tombol `BERHENTI DARURAT (HALT PERMANEN)`.
2. **Ekspor backup jurnal lokal** dari menu *Kontrol* (data Room memakai WAL tanpa `fallbackToDestructiveMigration`, jadi backup tetap wajib sebelum uninstall).
3. **Kembali ke build sebelumnya (`v4.6` / `versionCode = 16`):**
   - **PENTING:** Android tidak mengizinkan downgrade APK di atas versi lebih baru dengan `versionCode` lebih tinggi secara in-place.
   - Jika memakai **keystore tetap** dan hanya perlu menimpa bug dengan fix baru: revert commit bermasalah di branch rilis, naikkan `versionCode` ke `18`, jalankan tes & build release dengan keystore yang sama, lalu pasang *in-place* (data Room tetap utuh).
   - Jika terpaksa kembali ke APK `versionCode = 16`: pastikan backup jurnal sudah tersimpan, uninstall `v4.7`, install APK `v4.6` (ditandatangani keystore yang sama), lalu pulihkan backup jurnal.
4. **Rollback aturan Firestore (bila sudah di-deploy):** deploy ulang versi `firestore.rules` sebelumnya dari riwayat Git / Firebase Console.

---

## Checklist Uji di HP Asli (Wajib Sebelum Demo/Live)
- [ ] Pasang APK release bertanda tangan keystore tetap di atas versi lama (pastikan jurnal Room tidak hilang).
- [ ] Verifikasi izin notifikasi (`POST_NOTIFICATIONS`) di Android 13+ dan suara/getar kanal sinyal & konfluensi.
- [ ] Uji layanan latar belakang 24/5 pada **Doze mode** dan penghemat baterai merek HP (Xiaomi/Samsung/Oppo/Vivo/Pixel); ukur keterlambatan notifikasi (> 60 detik atau geser > 0,2R harus ditandai kedaluwarsa).
- [ ] Uji **reboot HP** dan **jaringan putus-nyambung** (data basi/offline harus memblokir entry dan menampilkan alasan jelas).
- [ ] Uji **HALT darurat** dan **batas rugi harian** tetap aktif setelah aplikasi ditutup paksa & dibuka kembali.
- [ ] Uji **Google Sign-In**, sinkronisasi Firestore, dan analisis AI (setelah `app/google-services.json` terpasang).
- [ ] Verifikasi **tampilan layar utama** di berbagai ukuran font & orientasi: arah, entry, SL, TP, lot, risiko USD, umur data, sumber data, dan alasan blokir terbaca jelas.
- [ ] Bandingkan harga quote & waktu tutup candle M15 aplikasi terhadap MT4/MT5 broker selama minimal 1 pekan aktif.
