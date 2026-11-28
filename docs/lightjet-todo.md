# LightJet 할 일 (피드백)

첫 macOS 빌드(`LightJet-262.11879.SNAPSHOT-aarch64.dmg`, 2026-11-27)를 설치해 써 본 뒤 받은 피드백입니다. 아직 작업하지 않았습니다.

## 디자인

- [ ] 실행할 때 보이는 스플래시 화면 디자인
- [ ] LightJet 아이콘 디자인 (지금은 임시 LJ 아이콘)

## 제거

- [ ] 프로그램 표시 언어는 영어만 남기고 나머지 제거
- [ ] 시작 화면의 Learn 관련 항목 제거
- [ ] 온보딩 투어(onboarding tour) 관련 기능 제거

## 검토만 (아직 구현하지 않음)

- [ ] 필요할 때만 인덱싱하기 (on-demand indexing). 대부분의 개발은 T3 Code에서 하므로 프로젝트를 열자마자 인덱싱할 필요가 없음.
  - 현재 (yometeku, 2026-11-28): 첫 열기 때 1,820개 파일을 약 2.6초 동안 인덱싱. 그 뒤로는 바뀐 파일만 확인해서 약 1.3초.
    - 시간이 많이 드는 인덱스: `Stubs` 7.1초, `IdIndex` 3.0초 (CPU 시간 합계). 파일 종류로는 Markdown, TextMate 문법 파일, XML 순.
  - 이미 있는 장치
    - 파일 이름 검색은 인덱스 없이 VFS에서 바로 찾음.
    - Registry 키 `indexing.filetype.over.vfs`, `indexing.id.over.vfs`를 켜면 파일 종류와 단어(Id) 인덱스를 미리 만들지 않고, 쓸 때 파일을 직접 훑어서 계산함 (`platform/lang-impl/src/com/intellij/util/indexing/FileBasedIndexScanUtil.java`).
    - `full.scanning.on.startup.can.be.skipped`: 조건이 맞으면 시작할 때 전체 스캔을 건너뜀 (`platform/lang-impl/src/com/intellij/util/indexing/unindexedFilesScannerStartup.kt`).
    - 상태 표시줄에서 인덱싱을 일시정지할 수 있음.
  - 안 되는 것: 가장 큰 `Stubs` 인덱스에는 필요할 때 계산하는 경로가 없음. 기능 대부분은 "인덱싱이 끝났으면 인덱스가 완전하다"는 전제로 동작하므로, 인덱싱을 미뤄 두면 결과가 비거나 틀릴 수 있음.
  - 실행할 때마다 두 번째 스캔이 돔 (2026-11-28, 시작 시간 타이머로 확인): JVM 시작 약 7.5초 뒤 `File type change: added - null, removed - null` 이유로 프로젝트 전체(2,495개 파일)를 다시 스캔해서 약 2초가 더 걸림. 이것 때문에 시작 시간이 약 9.6초로 나옴. 어떤 플러그인이 늦게 파일 종류를 등록하는지 찾으면 줄일 수 있음.
    - 원인 (2026-11-28): Atom Material Icons의 시작 작업 `IconPathPatcherActivity`가 `FileTypeManagerEx.fireFileTypesChanged()`(빈 이벤트)를 보내고, `FileBasedIndexFileTypeListener`가 이를 받아 전체 스캔을 예약함. 플러그인 아이콘과 규칙을 `intellij.idea.customization.base`(`src/lightjet/icons`, `resources/lightjet/atom`)로 옮겨 이벤트 없이 앱 시작 때 설치함. 사용자 확인: `docs/lightjet-checklists/icons.md`.
  - 실현 가능성
    - 쉬움: 큰 폴더를 Excluded로 지정, 플러그인을 빼서 인덱서 줄이기, 위 Registry 키 켜기. 모두 설정이나 번들 수준이라 원본 병합에 영향이 없음.
    - 어려움: 프로젝트를 열 때 인덱싱 예약을 막고 기능을 처음 쓸 때 시작하게 하기. 인덱싱 코어(`UnindexedFilesScanner`, `DumbService`)를 고쳐야 해서 원본을 병합할 때마다 충돌 위험이 있음. 위 방법을 다 쓴 뒤에도 측정상 필요할 때만 검토.
