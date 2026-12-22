# 마즌자로 브릿지 (Android)

[마즌자로](https://majeunjaro.github.io/) 웹 앱과 안드로이드 **헬스 커넥트(삼성 헬스 · 구글 피트니스)** 데이터를 연결하는 오픈소스 브릿지 앱입니다.

- 운동 세션 (걷기·유산소·근력 등) 및 오늘 걸음 수 동기화
- 선택한 기간(1일 · 7일 · 14일 · 30일 · 3개월 · **1년**)의 **전체 체중 기록** 동기화
- 기기 제공 시 인바디 항목(체지방률 · 제지방량 · 기초대사율 BMR) 동기화
- 하루 1회 백그라운드 자동 전송(WorkManager)

## 설치 방법

1. 오른쪽 **Releases** (또는 [최신 버전 바로가기](https://github.com/Majeunjaro/majeunjaro-health-bridge/releases/latest))에서 **`majeunjaro-bridge.apk`**를 내려받습니다.
2. 파일을 눌러 설치합니다.
3. 마즌자로 웹(`운동` 탭 또는 계정 설정 창)에서 **연동 코드(`MJ-XXXXXX`)**를 발급받아 앱에 입력합니다.
4. 헬스 커넥트 권한을 모두 허용하고 **지금 동기화**를 누릅니다.

## ⚠️ 설치 · 사용 중 자주 막히는 문제

- **“출처를 알 수 없는 앱” 차단**
  - 설치 안내 창의 **설정 → 이 출처 허용**을 켠 뒤 다시 설치하세요.
- **2~3분 멈추다가 “앱이 설치되지 않음” (Google Play 프로텍트)**
  - **Play 스토어 → 우측 상단 프로필 → Play 프로텍트 → 설정(톱니바퀴) → “Play 프로텍트로 앱 검사”**를 잠시 끄고 설치하세요.
  - 설치가 끝나면 다시 켜셔도 앱은 정상 작동합니다.
- **기존 버전 위에 업데이트가 안 될 때**
  - 고정 서명 키가 적용되기 전 버전과 서명이 다를 수 있습니다. **기존 브릿지 앱을 삭제**하고 새 APK를 설치해 주세요.
- **“헬스 커넥트” 앱이 안 보일 때**
  - 안드로이드 14 이상에서는 시스템에 내장되어 앱 아이콘이 없습니다. **휴대폰 설정 → 검색창에 `헬스 커넥트`**를 입력해 들어가세요.
- **체지방 · BMR(인바디)이 안 넘어올 때**
  - 사용 중인 체중계 앱의 **타사 앱 데이터 동기화**에서 **헬스 커넥트**가 켜져 있는지 확인하세요. 보통 연동한 시점 **이후 새로 측정한 값**부터 헬스 커넥트로 전달됩니다.

## 자동 릴리즈 · 고정 서명 키 (관리자용)

### 자동 Releases 업로드
GitHub 저장소에서 `v0.4.0`처럼 **`v`로 시작하는 태그**를 만들면 GitHub Actions가 APK를 빌드해 Releases에 자동으로 첨부합니다.

### 고정 서명 키 설정 (덮어쓰기 업데이트 지원)
한 번만 키를 만들어 GitHub **Settings → Secrets and variables → Actions**에 아래 4개를 등록하면, 이후 버전부터는 앱을 삭제하지 않고 덮어쓰기 업데이트가 됩니다.

```bash
keytool -genkeypair -v -keystore upload-keystore.jks   -keyalg RSA -keysize 2048 -validity 10000 -alias majeunjaro
base64 -w 0 upload-keystore.jks   # → KEYSTORE_BASE64
```

- `KEYSTORE_BASE64`: 위 base64 문자열
- `KEYSTORE_PASSWORD`: keystore 비밀번호
- `KEY_ALIAS`: `majeunjaro`
- `KEY_PASSWORD`: key 비밀번호

> ⚠️ `.jks` 파일은 저장소에 절대 커밋하지 마세요.
