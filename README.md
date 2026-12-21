# 마즌자로 헬스 브릿지 (Android Health Connect Bridge)

삼성 헬스 / 갤럭시 워치 / 갤럭시 핏에서 **헬스 커넥트(Health Connect)**로 모인 운동 기록·소모 칼로리·걸음 수·체중을 읽어 마즌자로로 전송하는 초소형 안드로이드 브릿지 앱입니다.

## 1. Android Studio 없이 APK 자동 빌드하기 (GitHub Actions)
1. GitHub에서 새 저장소 생성 (예: `majeunjaro-health-bridge`, Private 추천)
2. 이 폴더의 모든 파일(`.github/workflows/build-apk.yml` 포함)을 저장소 루트에 업로드(푸시)
3. GitHub 저장소 상단 **Actions** 탭 → **Build Android APK** 실행 확인
4. 초록 체크가 뜨면 클릭 → 하단 **Artifacts** → `majeunjaro-health-bridge-debug` 다운로드 → 압축 해제하면 `app-debug.apk`가 나옵니다.

## 2. 갤럭시 폰 설정
1. `app-debug.apk`를 폰으로 옮겨 설치 (출처를 알 수 없는 앱 허용)
2. **삼성 헬스** 앱 → `설정` → **Health Connect(헬스 커넥트)** 켜기 (운동·칼로리·걸음수·체중 쓰기 허용)
3. **마즌자로 헬스 브릿지** 앱 실행 → `1. 헬스 커넥트 권한 허용` → `2. 최근 7일 운동 읽기 테스트`
4. 검은 미리보기 박스에 갤럭시 워치/삼성 헬스 운동이 그대로 찍히면 읽기 성공!
