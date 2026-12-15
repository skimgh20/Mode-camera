# 까망카메라 (네이티브)

Kotlin + CameraX로 만든 안드로이드 카메라 앱. 웹앱을 감싼 게 아니라 네이티브로 직접 카메라를 다룬다.
대상 기기: Galaxy S25 Ultra (minSdk 26, compileSdk/targetSdk 35)

## 모드

하단 탭으로 전환하고, 모든 모드에서 📷 사진 / 🎬 동영상 교체가 된다.

- 🤳 **셀피**: 전면 카메라 기본, 3초 타이머, 좌우반전 토글
- 🎤 **콘서트**: 후면 카메라, 줌 슬라이더(1~10x) + 핀치 줌, 밝기(노출) 보정
- 👶 **브이로그**: 동영상 기본
- 🛍️ **제품**: 격자선 + 정사각형 가이드, 찍으면 정사각형으로 잘라 선명한 색감으로 저장

공통: 전면/후면 전환, 플래시(끔/자동/켬/손전등), 탭 초점, 최근 사진 썸네일.
설정은 상단 ⚙️ 설정 버튼으로 펼친다. 미리보기가 전체 화면이고 UI는 반투명 오버레이라 화면을 방해하지 않는다.

## 저장

- 사진: 갤러리 `Pictures/KkamangCamera` (MediaStore, 방향 자동 정상)
- 영상: 갤러리 `Movies/KkamangCamera` (MediaStore)

## 기본 카메라

- `STILL_IMAGE_CAMERA`: 기본 카메라 앱으로 지정 가능
  (설정 → 애플리케이션 → 기본 앱 선택 → 카메라)
- `IMAGE_CAPTURE`: 다른 앱 촬영 요청에 결과 반환
  (`EXTRA_OUTPUT` Uri 저장 / 없으면 썸네일 `data` 반환)
- `VIDEO_CAPTURE`: 다른 앱 동영상 요청에 결과 Uri 반환

## 빌드

GitHub Actions `build-apk` 워크플로가 Java 21 + Gradle 8.9 wrapper를 생성해
`assembleDebug`로 APK를 만들고 `kkamang-camera-apk` 아티팩트로 올린다.

로컬 빌드:

```bash
gradle wrapper --gradle-version 8.9
./gradlew assembleDebug
# app/build/outputs/apk/debug/app-debug.apk
```

## 설치

APK 파일을 받아 설치한다. 스토어에 없는 앱이라 설치할 때
"무시하고 설치"를 눌러야 할 수 있다.
