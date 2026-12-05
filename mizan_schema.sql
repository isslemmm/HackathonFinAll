-- MIZAN : schéma MySQL du MVP (MySQL 8.0.16+ pour l'application des CHECK)
CREATE DATABASE IF NOT EXISTS mizan CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE mizan;

CREATE TABLE users (
  id            INT AUTO_INCREMENT PRIMARY KEY,
  full_name     VARCHAR(120) NOT NULL,
  email         VARCHAR(255) NOT NULL UNIQUE,
  password_hash VARCHAR(255) NOT NULL,
  created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB;

CREATE TABLE businesses (
  id                  INT AUTO_INCREMENT PRIMARY KEY,
  user_id             INT NOT NULL UNIQUE,
  name                VARCHAR(120) NOT NULL,
  activity_type       VARCHAR(60)  NOT NULL,
  governorate         VARCHAR(60)  NOT NULL,
  delegation          VARCHAR(60),
  activity_start_year SMALLINT     NOT NULL,
  created_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_business_user FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB;

CREATE TABLE transactions (
  id               INT AUTO_INCREMENT PRIMARY KEY,
  business_id      INT NOT NULL,
  type             ENUM('REVENUE','EXPENSE') NOT NULL,
  category         VARCHAR(30) NOT NULL,
  amount_millimes  BIGINT NOT NULL,
  currency         CHAR(3) NOT NULL DEFAULT 'TND',
  transaction_date DATE NOT NULL,
  description      TEXT,
  raw_input        TEXT,
  input_method     ENUM('MANUAL','TEXT_AI','VOICE_AI','OCR') NOT NULL,
  provenance       ENUM('DECLAREE','JUSTIFIEE') NOT NULL DEFAULT 'DECLAREE',
  validated_at     DATETIME NOT NULL,
  created_at       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted_at       DATETIME,
  CONSTRAINT fk_tx_business FOREIGN KEY (business_id) REFERENCES businesses(id),
  CONSTRAINT chk_tx_amount CHECK (amount_millimes > 0),
  CONSTRAINT chk_tx_currency CHECK (currency = 'TND'),
  CONSTRAINT chk_tx_category CHECK (
    (type = 'REVENUE' AND category IN ('SALES','SERVICES','OTHER_INCOME')) OR
    (type = 'EXPENSE' AND category IN ('STOCK_PURCHASE','RENT','UTILITIES','TRANSPORT',
                                       'SALARIES','EQUIPMENT','TAXES_FEES','OTHER_EXPENSE'))
  ),
  INDEX idx_tx_business_date (business_id, transaction_date)
) ENGINE=InnoDB;

CREATE TABLE evidence (
  id             INT AUTO_INCREMENT PRIMARY KEY,
  transaction_id INT NOT NULL,
  file_path      VARCHAR(255) NOT NULL,
  mime_type      VARCHAR(80)  NOT NULL,
  sha256         CHAR(64)     NOT NULL,
  uploaded_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_evidence_tx FOREIGN KEY (transaction_id) REFERENCES transactions(id),
  INDEX idx_evidence_sha (sha256)
) ENGINE=InnoDB;

CREATE TABLE financial_profiles (
  id             INT AUTO_INCREMENT PRIMARY KEY,
  business_id    INT NOT NULL,
  period_start   DATE NOT NULL,
  period_end     DATE NOT NULL,
  metrics_json   JSON NOT NULL,
  engine_version VARCHAR(20)  NOT NULL,
  pdf_path       VARCHAR(255) NOT NULL,
  pdf_sha256     CHAR(64)     NOT NULL,
  generated_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_profile_business FOREIGN KEY (business_id) REFERENCES businesses(id),
  CONSTRAINT chk_profile_period CHECK (period_end >= period_start)
) ENGINE=InnoDB;

CREATE TABLE sharing_consents (
  id                   INT AUTO_INCREMENT PRIMARY KEY,
  financial_profile_id INT NOT NULL,
  user_id              INT NOT NULL,
  recipient_label      VARCHAR(120) NOT NULL,
  method               ENUM('DOWNLOAD','LINK','QR') NOT NULL,
  token_hash           CHAR(64) UNIQUE,
  granted_at           DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  expires_at           DATETIME,
  revoked_at           DATETIME,
  CONSTRAINT fk_consent_profile FOREIGN KEY (financial_profile_id) REFERENCES financial_profiles(id),
  CONSTRAINT fk_consent_user FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB;
