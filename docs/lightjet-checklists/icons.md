# LightJet 내장 아이콘 사용자 확인

설치된 앱: LightJet r7 + 내장 Atom Material 아이콘 (커밋 `7fe619237513`까지). Atom Material Icons 플러그인을 빼고, 같은 아이콘을 LightJet 안에서 직접 그립니다. 목적은 실행할 때마다 생기던 두 번째 전체 스캔을 없애는 것입니다.
테스트 폴더 열기: `open -na /Applications/LightJet.app --args ~/LightJet-builds/ui-check`

## 먼저

- [ ] LightJet > About LightJet에서 빌드 날짜가 **2026-11-28, 한국 시간 22:52–22:56(GMT 13:52–13:56) 사이**인지 확인합니다. 다르면 다른 LightJet 복사본이 열린 것이니 여기서 멈추고 알려 주세요.
- [ ] Settings > Plugins > Installed에서 **Atom Material Icons**를 끄거나(Disable) 지운 뒤 LightJet을 다시 시작합니다. Material Theme UI Lite는 그대로 둡니다.

## 파일·폴더 아이콘

- [ ] Project 뷰에서 파일 아이콘이 예전(Atom) 모양인지 확인합니다: README.md, data.json, config.yaml, run.sh, index.html, `src/demo`의 Java 파일, sample.kt, build.gradle.kts.
- [ ] 폴더 아이콘을 확인합니다: `src`, `test`(있으면), `.github`(있으면). Flutter 프로젝트가 있으면 `android`, `ios`, `lib` 폴더와 `*_test.dart` 파일 아이콘도 봅니다.
- [ ] 파일을 몇 개 열어 편집기 탭의 아이콘도 같은 모양인지 확인합니다.
- [ ] 폴더를 펼쳐도 아이콘이 닫힌 폴더 모양 그대로입니다. 예전에는 열린 폴더 모양으로 바뀌었는데, 이번에는 일부러 뺐습니다. 아쉬우면 알려 주세요.

## UI 아이콘

- [ ] 도구 창 줄, 툴바, 설정(톱니바퀴), 새로고침, Git(브랜치, 커밋) 아이콘이 예전 Atom 모양인지 확인합니다. 원본 IntelliJ 아이콘과 섞여 보이는 곳이 있으면 어디인지 적어 주세요.
- [ ] Settings > Appearance & Behavior > Appearance에서 Material Theme UI Lite 테마가 그대로인지 확인합니다.
- [ ] 트리 펼침 화살표 모양이 예전과 다를 수 있습니다(화살표 스타일 설정은 옮기지 않았습니다). 어떻게 보이는지 적어 주세요.

## 시작 시간

- [ ] 프로젝트를 연 뒤 시작 시간 알림의 숫자를 적어 주세요. r7은 약 5.8초였습니다. 두 번째 스캔이 없어지면 약 1초 줄어야 합니다.
- [ ] 위 확인이 끝나면 LightJet을 종료해 주세요. 에이전트가 로그에서 두 번째 스캔(`File type change`)이 사라졌는지 확인합니다.

## 참고

- 아이콘과 규칙은 Atom Material Icons 210.0.2(MIT)에서 가져왔고, 직접 켜 두셨던 규칙 43개(Test Dart, Android 폴더 등)도 포함했습니다. 설정 화면은 없습니다. 규칙을 바꾸려면 `idea/customization/base/tools/import_atom_icons.py`를 다시 실행합니다.
- 되돌리려면 `~/LightJet-builds/lightjet-r7.dmg`를 다시 설치하고 Atom Material Icons를 다시 켭니다.

JetBrains Toolbox의 LightJet 업데이트를 누르면 원본 IDEA로 바뀔 수 있으므로 누르지 마세요.

문제가 있으면 수행한 항목과 조작, 기대한 결과, 실제 보인 내용, 가능하면 화면 사진을 알려 주세요.
