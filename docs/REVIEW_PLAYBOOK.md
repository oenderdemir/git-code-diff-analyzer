# Diff Review Playbook

Bu doküman, `git-code-diff-analyzer` çıktısını kullanarak başka bir projede "çok önemli değişiklik var mı?" sorusuna sistematik şekilde cevap vermek için hazırlanmıştır.

## 1. Amaç

Bu aracın görevi nihai kararı vermek değildir. Asıl görevi:

- yüksek riskli dosyaları hızlı biçimde öne çıkarmak
- gürültüyü azaltmak
- manuel inceleme yapılacak dar bir dosya kümesi çıkarmak

Bu yüzden değerlendirme iki aşamalı yapılmalıdır:

1. Otomatik tarama ile riskli alanları bul
2. Riskli alanları manuel olarak yorumla

## 2. Analiz Öncesi Kontrol

Analiz çalıştırmadan önce aşağıdakileri netleştir:

- Karşılaştırılan iki revizyon gerçekten doğru mu
- Analiz edilen projenin `javaVersion` değeri doğru mu
- Generated source dosyaları filtreleniyor mu
- Move/refactor tespiti açık mı
- Gerekirse projeye özel exclude pattern'ları eklendi mi

Önerilen request:

```json
{
  "repoPath": "C:/path/to/project",
  "oldRevision": "OLD_SHA",
  "newRevision": "NEW_SHA",
  "javaVersion": 17,
  "ignoreImports": true,
  "ignoreComments": true,
  "ignoreWhitespace": true,
  "ignoreGeneratedSources": true,
  "detectMoves": true
}
```

## 3. İnceleme Akışı

Önerilen inceleme sırası:

1. `summary` alanına bak
2. `highSignalFiles` listesini incele
3. `importance = CRITICAL` ve `importance = HIGH` dosyalarını ayıkla
4. Bu dosyalardaki `changes` listesini change type bazında grupla
5. Gerçek davranış değişikliği taşıyan dosyaları manuel code review ile incele
6. Sonunda kısa risk raporu çıkar

## 4. Önceliklendirme Kuralları

İlk bakışta en önemli sinyaller:

- `METHOD_SIGNATURE_CHANGED`
- `METHOD_BODY_CHANGED`
- `INHERITANCE_CHANGED`
- `EXCEPTION_ADDED`
- `EXCEPTION_REMOVED`
- `NULL_CHECK_ADDED`
- `NULL_CHECK_REMOVED`
- `RETURN_STATEMENT_CHANGED`
- `TRY_CATCH_ADDED`
- `TRY_CATCH_REMOVED`

Daha dikkatli yorumlanması gereken sinyaller:

- `ANNOTATION_CHANGED`
- `MODIFIER_CHANGED`
- `METHOD_ADDED`
- `METHOD_REMOVED`
- `FIELD_CHANGED`

Genelde düşük sinyal kabul edilebilecek alanlar:

- sadece generated dosyalar
- yalnızca `PACKAGE_CHANGED`
- yalnızca `CLASS_MOVED`
- sadece comment/whitespace etkisi

## 5. Çok Önemli Değişiklik Kriterleri

Bir değişikliği "çok önemli" saymak için aşağıdaki sorulardan en az birine güçlü cevap ver:

- Public API davranışı değişmiş mi
- Security, auth, permission veya filter katmanına dokunulmuş mu
- Exception fırlatma davranışı değişmiş mi
- Null-check eklenmiş veya kaldırılmış mı
- Return davranışı değişmiş mi
- Transaction, cache, validation, retry veya interceptor davranışı etkilenmiş mi
- Base repository, base service veya inheritance yapısı değişmiş mi
- Controller, service veya repository arasında veri akışı değişmiş mi
- Silent failure veya veri bozulması üretebilecek bir fark var mı

## 6. Dosya Türüne Göre Okuma Stratejisi

### Controller

Şunlara bak:

- endpoint ekleme veya silme
- request mapping değişimi
- validation annotation değişimi
- response tipi değişimi
- servis çağrısı mantığı değişimi

### Service

Şunlara bak:

- business rule değişimi
- if/else akışı
- null-check ve exception davranışı
- dış sistem çağrıları
- veri dönüştürme mantığı

### Repository / Infrastructure

Şunlara bak:

- inheritance değişimi
- query davranışı
- base repository geçişi
- transaction veya persistence etkisi

### Config / Security

Şunlara bak:

- bean tanımı değişimi
- filter/interceptor ekleme veya kaldırma
- CORS, JWT, security chain değişimi
- property binding ve configuration annotation değişimi

## 7. Change Type Yorumlama Rehberi

| Change Type | Yorum | İnceleme Önceliği |
| --- | --- | --- |
| `METHOD_SIGNATURE_CHANGED` | API sözleşmesi değişmiş olabilir | Çok yüksek |
| `METHOD_BODY_CHANGED` | Davranış değişmiş olabilir | Çok yüksek |
| `INHERITANCE_CHANGED` | Mimari ve çalışma davranışı etkilenebilir | Çok yüksek |
| `EXCEPTION_ADDED` / `EXCEPTION_REMOVED` | Hata akışı değişmiş olabilir | Çok yüksek |
| `NULL_CHECK_ADDED` / `NULL_CHECK_REMOVED` | Runtime davranışı değişebilir | Çok yüksek |
| `RETURN_STATEMENT_CHANGED` | Çıktı davranışı değişmiş olabilir | Çok yüksek |
| `TRY_CATCH_ADDED` / `TRY_CATCH_REMOVED` | Hata yutma veya yön değiştirme olabilir | Çok yüksek |
| `ANNOTATION_CHANGED` | Özellikle Spring, validation, transaction anotasyonlarında kritik olabilir | Yüksek |
| `FIELD_CHANGED` | Nesne durumu veya DI etkilenebilir | Yüksek |
| `METHOD_ADDED` / `METHOD_REMOVED` | Yeni davranış veya eksilen davranış olabilir | Orta-Yüksek |
| `CLASS_MOVED` / `PACKAGE_CHANGED` | Çoğu zaman refactor, bazen wiring etkisi olabilir | Düşük-Orta |

## 8. `METHOD_BODY_CHANGED` Nasıl Okunmalı

Bu araç artık method bazında satır aralığı verir:

- `oldStartLine`
- `oldEndLine`
- `newStartLine`
- `newEndLine`

Bu alanlar, tam dosya diff'i açmadan önce methodun eski ve yeni konumunu bulmak için kullanılır.

Önerilen okuma sırası:

1. Method imzasını oku
2. Satır aralığını not al
3. Aynı method için gelen ileri seviye GumTree change type'larına bak
4. Özellikle `IF_ADDED`, `EXCEPTION_ADDED`, `NULL_CHECK_ADDED`, `RETURN_STATEMENT_CHANGED` varsa önce onları yorumla

## 9. Hızlı Eleme Kuralı

Bir dosyayı hızlıca "muhtemelen önemsiz" sayabilirsin, eğer:

- `importance = LOW` veya `IGNORE`
- `changes` boş
- sadece `PACKAGE_CHANGED`
- sadece `CLASS_MOVED`
- generated dosya veya generated pattern eşleşmesi

Bir dosyayı hızlıca "hemen incele" listesine al:

- `importance = CRITICAL`
- `importance = HIGH`
- `METHOD_BODY_CHANGED` içeriyor
- `METHOD_SIGNATURE_CHANGED` içeriyor
- security/config/base infrastructure dosyası

## 10. Pratik İnceleme Şablonu

Her yüksek riskli dosya için aşağıdaki kısa formatı doldur:

```text
Dosya:
Değişiklik tipi:
Etkilenen method veya class:
Eski davranış:
Yeni davranış:
Risk:
Etkilenen katman:
Aksiyon:
```

## 11. Final Rapor Şablonu

İnceleme sonunda aşağıdaki format kullanılabilir:

```text
Genel Sonuç:
Karşılaştırılan revizyonlar arasında kritik seviyede değişiklikler vardır / yoktur.

Kesin Kritik Değişiklikler:
- ...
- ...

Muhtemel Kritik Değişiklikler:
- ...
- ...

Refactor / Gürültü:
- ...
- ...

Manuel Doğrulama Gerektiren Noktalar:
- ...
- ...
```

## 12. Örnek Sonuç Yorumu

Örnek yorum:

```text
Bu diff içinde generated source gürültüsü filtrelendikten sonra asıl risk, security ve service katmanındaki method body değişikliklerinde toplanıyor. Özellikle null-check, exception ve return davranışı değişen methodlar business logic etkisi taşıyor. Package move veya class move görünen dosyalar ise tek başına kritik kabul edilmedi.
```

## 13. Dikkat Edilmesi Gereken Sınırlar

Bu araç aşağıdakileri eksik yakalayabilir veya hiç yakalamayabilir:

- SQL migration değişiklikleri
- `application.yml` ve environment davranışı
- Docker, deployment ve infra ayarları
- Java dışı script veya config değişiklikleri
- Runtime entegrasyon etkileri

Bu yüzden kritik projelerde ek olarak şunlar da ayrıca incelenmelidir:

- config dosyaları
- migration dosyaları
- build ve deployment dosyaları
- dış sistem entegrasyon noktaları

## 14. Önerilen Çalışma Biçimi

En verimli akış:

1. Aracı çalıştır
2. `highSignalFiles` listesini çıkar
3. `CRITICAL` ve `HIGH` dosyaları ayıkla
4. Method body ve signature değişikliklerini öncele
5. Security, config ve base infrastructure dosyalarını ayrıca kontrol et
6. Sonuçları kısa risk raporuna dönüştür

Bu playbook'un amacı, incelemeyi rastgele değil tekrar edilebilir ve savunulabilir hale getirmektir.
