# CloudForge

CloudForge, uygulamaların **CI/CD, dağıtım (deployment), canlı zaman çizelgesi (timeline) ve geri alma (rollback)** süreçlerini tek bir kontrol panelinden yönetmek için geliştirilmiş bir **Self-Service Delivery Control Plane** projesidir.

---

## Temel Özellikler

- **Uygulama Kaydı (Application Registry):** Uygulama adı, GitHub repository adresi ve varsayılan branch yönetimi
- **Panel Üzerinden AWS Bağlantısı:** IAM Access Key / Secret Key ile gerçek **AWS STS (`GetCallerIdentity`)** doğrulaması ve **AES-256-GCM** ile şifreli saklama
- **Tek Tıkla AWS Runtime Kurulumu:** Bağlı AWS hesabında otomatik **ECR, Security Group, CloudWatch Logs, IAM Role, ALB + Target Group ve ECS Fargate Cluster** oluşturma ve temizleme (`Destroy Runtime`)
- **Otomatik GitHub → ECR → ECS Dağıtımı:** Repository kökündeki `Dockerfile` (ve `EXPOSE` portu) algılanarak `linux/amd64` imaj üretilir, ECR'a yüklenir ve ECS Fargate üzerinde yayına alınır
- **Canlı Zaman Çizelgesi (Execution Timeline):** `REQUESTED → STARTED → JENKINS_TRIGGERED → SUCCEEDED / FAILED` adımlarının anlık takibi ve hata nedeni (`failureReason`) gösterimi
- **Rollback Desteği:** Başarısız dağıtımda otomatik geri alma ve arayüzden `SUCCEEDED` sürümlere tek tuşla rollback
- **Yerel Demo Modu (`mock`):** AWS hesabı bağlanmadığında bile tüm kontrol paneli, veritabanı ve timeline akışını yerelde çalıştırma

---

## Kullanılan Teknolojiler

| Katman | Teknolojiler |
|---|---|
| **Backend** | Java 21, Spring Boot, Spring Data JPA, Flyway, PostgreSQL 16, AWS SDK v2 (`sts`, `ecr`, `ecs`, `ec2`, `elbv2`, `iam`, `cloudwatchlogs`) |
| **Frontend** | React, TypeScript, Vite, Nginx |
| **CI/CD & IaC** | GitHub Actions (OIDC), Jenkins (`deploy-ecs.sh`, `Jenkinsfile.release`), Terraform |
| **Konteyner & İzleme** | Docker, Docker Compose, Spring Boot Actuator, Prometheus, Grafana, CloudWatch |
| **Güvenlik** | AES-256-GCM Secret Şifreleme, GitHub OIDC, Immutable Git SHA Tagleri, Non-root Container, Trivy, Checkov, TFLint |

---

## Repository Yapısı

```text
cloudforge/
├── apps/
│   ├── platform-backend/     # Spring Boot kontrol düzlemi API ve AWS orkestrasyonu
│   ├── platform-frontend/    # React + TypeScript kontrol paneli
│   └── demo-app/             # Örnek hedef uygulama (Todo API + /api/version + Actuator)
├── infrastructure/
│   ├── terraform/            # AWS VPC, ECR, ECS Fargate, ALB, RDS ve OIDC IaC modülleri
│   ├── jenkins/              # Jenkins pipeline ve deploy-ecs.sh betikleri
│   └── monitoring/           # Prometheus ve Grafana yapılandırmaları
├── scripts/                  # platform-smoke-test.sh ve demo-smoke-test.sh
├── .github/workflows/        # GitHub Actions CI hatları
└── docker-compose.platform.yml
```

---

## Hızlı Başlangıç (Yerel Çalıştırma)

```bash
make platform-up      # Veritabanı, backend ve frontend konteynerlerini başlatır
make platform-ps      # Servis durumlarını listeler
make platform-smoke   # Uçtan uca smoke test çalıştırır
make platform-down    # Konteynerleri durdurur
```

* **Kontrol Paneli (Frontend):** `http://localhost:3000`
* **Backend API & Health:** `http://localhost:8090` (`/actuator/health`)

### Panel Üzerinden Kullanım Adımları

1. **Uygulama Ekle:** `Applications` formundan uygulama adı, GitHub repository URL'si ve branch bilgisini girerek kaydedin.
2. **AWS Bağla (Opsiyonel — Gerçek AWS Dağıtımı İçin):** Sağ üstten `Connect AWS` butonuna tıklayıp Region ve IAM anahtarlarınızla doğrulama yapın, ardından `Provision AWS Runtime` ile altyapıyı hazırlayın.
3. **Dağıtım Başlat:** `Deploy Release` bölümünden ortam (`DEVELOPMENT`, `STAGING`, `PRODUCTION`) ve değişmez **Git SHA / Image Tag** girip `Start Deployment` butonuna basın.
4. **İzle ve Geri Al:** `Deployment History` tablosundan satıra tıklayarak `Execution Timeline` adımlarını inceleyin; `SUCCEEDED` sürümler arasında `Rollback` ile geçiş yapın.
5. **Temizlik:** AWS testiniz bittiğinde `Connect AWS` penceresinden `Destroy Runtime` butonuna basarak AWS kaynaklarını kaldırın.

---

## Test ve Doğrulama Komutları

```bash
# Platform Backend birim testleri
mvn -f apps/platform-backend/pom.xml test

# Demo uygulama birim ve Testcontainers entegrasyon testleri
mvn -f apps/demo-app/pom.xml test

# Frontend lint ve production derleme
npm --prefix apps/platform-frontend run lint
npm --prefix apps/platform-frontend run build

# Terraform plan kontrolü
make -C infrastructure/terraform dev-plan
```

---

## Bilinen Sınırlamalar

- **Tek Kullanıcılı Kontrol Düzlemi:** Mevcut sürüm yerel / tek ekip kullanımı için tasarlanmıştır; kullanıcı girişi (JWT) ve multi-tenant izolasyonu gelecek geliştirme adımıdır.
- **Public GitHub Repoları:** Otomatik klonlama/derleme akışı şimdilik herkese açık GitHub repolarını destekler.
- **HTTP ALB:** Varsayılan tek tıkla kurulum HTTP (port 80) üzerinden çalışır; üretim için ACM sertifikası ve HTTPS önerilir.
