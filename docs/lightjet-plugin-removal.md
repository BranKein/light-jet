# LightJet 번들 플러그인 제거 계획

이 문서만 읽고도 제거 작업을 이어서 할 수 있도록 썼습니다.
먼저 [프로젝트 규칙](../.ai/local.md), [계획](lightjet-plan.md), [브랜치 전략](lightjet-branch-strategy.md)을 읽으세요.
제거 대상은 사용자가 [번들 플러그인 목록](lightjet-bundled-plugins.md)에서 **제거**로 표시한 플러그인입니다.

## 현재 상태

진행 상황은 이 표에서 관리합니다. 한 단계를 끝낼 때마다 표를 고치세요.

| 단계 | 태그 | 상태 | 내용 |
| --- | --- | --- | --- |
| r0 | `lightjet-r0` | 기준점 | 제거 전. 브랜딩, 시작 시간 타이머, 기본 최대 힙 4096m |
| r1 | `lightjet-r1` | 완료 (2026-11-28) | 학습, 키맵, 부가 도구 |
| r2 | `lightjet-r2` | 완료 (2026-11-28) | Java 부가 도구 |
| r3 | `lightjet-r3` | 완료 (2026-11-28) | 빌드 도구 연동 (Gradle, Maven) |
| r4 | `lightjet-r4` | 완료 (2026-11-28) | 테스트 프레임워크 연동 |
| r5 | `lightjet-r5` | 완료 (2026-11-28) | Groovy, Properties |
| r6 | `lightjet-r6` | 완료 (2026-11-28) | Kotlin |
| r7 | `lightjet-r7` | 완료 (2026-11-28) | 플랫폼 부가 도구 (Services만) |

r0 태그는 첫 작업을 시작하기 전에 `lightjet-dev`의 그 시점 커밋에 붙입니다.
r0의 측정값으로는 [측정 기록](lightjet-measurements.md)의 Baseline 2 중 4096m 행을 씁니다.

## 제거 순서

의존성이 적고 위험이 낮은 묶음부터 진행합니다.
각 단계는 앞 단계까지 제거한 상태에 더해서 제거합니다.
2026-11-28에 `/Applications/LightJet.app`(r0과 같은 플러그인 구성)을 `docs/lightjet-plugin-deps.py`로 검사했습니다. r1부터 r7까지 각 단계의 누적 제거 목록 모두, 남는 플러그인의 필수 의존성을 깨뜨리지 않았습니다.

괄호 안은 모듈 이름과 설치된 앱의 `Contents/plugins` 아래 폴더 이름입니다.

### r1. 학습, 키맵, 부가 도구

다른 플러그인이 필수로 의존하지 않는 묶음입니다.

- IDE Features Trainer (`intellij.featuresTrainer`, `featuresTrainer`). 학습 레슨과 온보딩 투어를 이 플러그인이 제공합니다. 시작 화면의 Learn 탭 자체는 플랫폼(`LearnIdeWelcomeTab`)이 제공하므로 남습니다. [할 일 목록](lightjet-todo.md)의 해당 항목도 함께 확인하세요.
- Eclipse keymap (`intellij.keymap.eclipse`, `keymap-eclipse`)
- Visual Studio keymap (`intellij.keymap.visualStudio`, `keymap-visualStudio`)
- NetBeans keymap (`intellij.keymap.netbeans`, `keymap-netbeans`)
- Performance Testing (`intellij.performanceTesting`, `performanceTesting`). Git에는 선택적 연동만 있습니다.
- Grazie (`intellij.grazie`, `grazie`). plantuml4idea에는 선택적 연동만 있습니다.
- Copyright (`intellij.copyright`, `copyright`). Images에는 선택적 연동만 있습니다.
- GitLab (`intellij.vcs.gitlab`, `vcs-gitlab`)

단계별 확인:
- Help 메뉴에 학습(Learn IDE Features) 항목이 없고, 온보딩 투어가 뜨지 않습니다. 시작 화면의 Learn 탭은 플랫폼 기능이라 남습니다.
- Settings > Keymap 목록에 Eclipse, Visual Studio, NetBeans가 없습니다.
- Git 기능 전체와 PlantUML 미리보기, 이미지 보기가 그대로 동작합니다.

### r2. Java 부가 도구

모두 Java 플러그인 위에서 동작하는 부가 기능입니다. Java 플러그인 자체는 남깁니다.

- Bytecode Viewer (`intellij.java.byteCodeViewer`, `java-byteCodeViewer`)
- Java Decompiler (`intellij.java.decompiler`, `java-decompiler`)
- Java internationalization (`intellij.java.i18n`, `java-i18n`)
- Java Coverage (`intellij.java.coverage`, `java-coverage`)
- Eclipse integration (`intellij.eclipse`, `eclipse`)
- JavaFX (`intellij.javaFX.community`, `javaFX`)

단계별 확인:
- Java 파일의 편집, 색상, 심볼 이동, Find Usages가 동작합니다.
- 소스가 없는 라이브러리 클래스로 이동하면, 디컴파일된 코드 대신 메서드 시그니처만 있는 스텁이 보이는 것이 정상입니다.

### r3. 빌드 도구 연동

Gradle과 Maven 프로젝트 가져오기 기능을 뺍니다. 같은 묶음 안에서 서로 의존하므로 한 번에 제거합니다.
Kotlin과 Maven이 필수로 의존하는 Artifact resolver(`intellij.java.aetherDependencyResolver.plugin`)는 r6까지 남깁니다.

- Declarative Gradle language (`intellij.android.gradle.declarative.lang.ide`, `android-gradle-declarative-lang-ide`)
- Android Gradle DSL (`intellij.android.gradle.dsl`, `android-gradle-dsl`)
- Gradle for Java (`intellij.gradle.java.plugin`, `gradle-java-plugin`)
- Gradle (`intellij.gradle.plugin`, `gradle-plugin`)
- Maven (`intellij.maven.plugin`, `maven-plugin`)
- Artifacts Repository Search (`intellij.repository.search`, `repository-search`)

단계별 확인:
- Gradle 또는 Maven 파일이 있는 프로젝트를 열어도 가져오기 알림이 뜨지 않고, Gradle과 Maven 도구 창이 없습니다.
- `build.gradle`과 `pom.xml`이 여전히 열리고 색상이 보입니다. 이 시점에는 Groovy와 XML 지원이 남아 있습니다.

### r4. 테스트 프레임워크 연동

- JUnit (`intellij.junit`, `junit`)
- TestNG (`intellij.testng`, `testng`)

Test Runner(`intellij.platform.testRunner.plugin`)는 제거할 수 없습니다. 필수 플러그인인 Java IDE customization이 이 플러그인의 `intellij.platform.testRunner` 모듈에 필수로 의존합니다.

단계별 확인:
- 테스트 파일을 열어도 편집기 왼쪽 여백에 실행 아이콘이 없습니다. 파일 편집은 그대로 됩니다.

### r5. Groovy, Properties

Properties는 Groovy, Gradle for Java, Java i18n, Maven이 필수로 의존합니다. 그래서 이 플러그인들이 모두 빠진 뒤인 이 단계에서 제거합니다.

- Groovy (`intellij.groovy`, `Groovy`)
- Groovy live templates (`intellij.groovy.live.templates`, `groovy-live-templates`)
- Groovy scripting (`intellij.groovy.scripting`, `groovy-scripting`)
- Properties (`intellij.properties`, `properties`)

단계별 확인:
- `.groovy`와 `.gradle` 파일에 TextMate의 groovy 번들로 색상이 입혀집니다.
- `.properties` 파일이 열리고 편집됩니다. 어떤 방식으로 색상이 표시되는지 기록하세요.

### r6. Kotlin

가장 큰 플러그인이라 따로 측정합니다. 시작 시간과 메모리가 가장 크게 바뀔 것으로 예상합니다.

- Kotlin (`kotlin.plugin`, `Kotlin`). 소스에서는 `KotlinPluginBuilder.MAIN_KOTLIN_PLUGIN_MODULE`로 참조합니다.
- Compose IDE support (`intellij.compose.ide.plugin`, `compose-ide-plugin`). Kotlin에 필수로 의존합니다.
- Artifact resolver (`intellij.java.aetherDependencyResolver.plugin`, `java-aetherDependencyResolver-plugin`): 유지 (Java가 필요로 함, r6에서 확인).

단계별 확인:
- `.kt`와 `.kts` 파일에 TextMate의 kotlin 번들로 색상이 입혀집니다.
- 실행할 때마다 생기는 두 번째 전체 스캔(`File type change`)이 아직 있는지 `idea.log`에서 확인하고 기록하세요. 원인을 찾을 단서가 됩니다.

### r7. 플랫폼 부가 도구

플랫폼 기본 목록(`DEFAULT_BUNDLED_PLUGINS`)에 있는 플러그인입니다.
계획에서는 빌드로 확인할 때까지 남기기로 했었기 때문에 마지막에 제거합니다.

- Structural Search (`intellij.platform.structuralSearch.plugin`, `platform-structuralSearch-plugin`): 유지 (Java가 필요로 함, r7에서 확인). Java가 필수로 싣는 `intellij.java.typeMigration`이 `intellij.platform.structuralSearch`에 의존합니다.
- Services (`intellij.platform.execution.serviceView.plugin`, `platform-execution-serviceView-plugin`)
- TODO (`intellij.platform.todo.plugin`, `platform-todo-plugin`): 유지 (Java가 필요로 함, r7에서 확인). `intellij.java.impl`이 `intellij.platform.todo`와 `intellij.platform.todo.backend`에 의존합니다.

단계별 확인:
- Find in Files, Search Everywhere, Replace in Files가 동작합니다.
- Services 도구 창이 없습니다. Structural Search(Edit > Find > Search Structurally)와 TODO 도구 창은 남아 있습니다.

### 이번 계획에서 빼는 것

- DevKit Runtime(`intellij.dev`)은 평소 사용용 `light-jet`에서만 뺍니다. 개발용 `light-jet-dev`에는 남깁니다. 두 변형이 아직 분리되지 않았으므로, 변형을 나눈 뒤에 따로 진행합니다.
- Test Runner는 위의 이유로 남깁니다.
- 목록에서 아무 표시도 하지 않은 플러그인(예: TOML)은 보류이므로 남깁니다.

## 제거하는 방법

제품 정의 파일 한 곳만 고칩니다. 원본 소스를 삭제하거나 플랫폼 공통 목록을 고치지 않습니다.
이렇게 하면 원본을 병합할 때 충돌이 거의 생기지 않습니다.

[IdeaCommunityProperties.kt](../build/src/org/jetbrains/intellij/build/IdeaCommunityProperties.kt)에서 `productLayout.bundledPluginModules`를 정하는 부분을 다음 모양으로 바꿉니다.
r1에서 이 구조를 처음 만들고, 다음 단계부터는 목록에 한 묶음씩 추가합니다.

```kotlin
// LightJet: bundled plugins removed from the product, by release. See docs/lightjet-plugin-removal.md.
private val LIGHTJET_EXCLUDED_PLUGINS: List<String> = listOf(
  // r1: learning, keymaps, optional tools
  "intellij.featuresTrainer",
  "intellij.keymap.eclipse",
  // ...
)
```

```kotlin
    val bundledPlugins = IDEA_BUNDLED_PLUGINS + sequenceOf(
      "intellij.javaFX.community"
    )
    val unknownExclusions = LIGHTJET_EXCLUDED_PLUGINS - bundledPlugins.toSet()
    check(unknownExclusions.isEmpty()) { "LightJet excludes plugins that are not bundled: $unknownExclusions" }
    productLayout.bundledPluginModules = bundledPlugins.removeAll(LIGHTJET_EXCLUDED_PLUGINS)
```

`check`는 원본이 플러그인 이름을 바꾸거나 옮겼을 때, 제외 목록이 아무 효과 없이 지나가는 일을 막습니다.

참고:
- `productLayout.buildAllCompatiblePlugins = true` 때문에, 번들에서 뺀 플러그인도 별도 ZIP으로 빌드될 수 있습니다. 패키지 내용에는 영향이 없고 빌드 시간만 늘어납니다. 이 설정을 바꾸려면 사용자에게 먼저 물어보세요.
- 모듈 이름은 설치된 앱의 폴더 이름과 다릅니다. 예를 들어 `intellij.platform.todo.plugin`의 폴더는 `platform-todo-plugin`입니다. 위 단계 목록에 둘 다 적어 두었습니다.

## 단계마다 하는 작업

### 1. 준비

1. 사용량을 확인합니다: `node ~/.claude/scripts/claude-usage.mjs --json`. 설치 파일 빌드와 측정(6회, 회당 약 2–3분)에 시간이 오래 걸리므로, 한도가 가까우면 시작하지 마세요.
2. 단계마다 새 브랜치에서 작업합니다. `lightjet-dev`에 직접 커밋하지 마세요. `lightjet-dev`의 작업 트리가 깨끗하고 앞 단계가 병합되어 있는지(`git tag --list 'lightjet-r*'`) 확인한 뒤, 단계 브랜치를 만듭니다: `git switch -c lightjet/remove-rN lightjet-dev`. 앞 단계의 브랜치를 이어서 쓰지 않습니다.
3. r1을 시작하기 전이라면 기준점 태그를 만듭니다: `git tag -a lightjet-r0 -m "LightJet r0: before plugin removal"`.
4. 의존성을 검사합니다. 지금 설치된 앱과, 이번 단계까지의 누적 제거 목록(폴더 이름)을 넣습니다.
   ```sh
   python3 -I docs/lightjet-plugin-deps.py /Applications/LightJet.app check featuresTrainer,keymap-eclipse,...
   ```
   앞 단계에서 뺀 폴더는 이미 앱에 없으므로 `not in the app: ...` 줄이 나옵니다. 그 줄에 앞 단계의 폴더만 있고 `X requires Y` 줄이 없으면 통과입니다. 이번 단계의 폴더만 넣어서 한 번 더 실행하면 `OK`가 나와야 합니다.
   통과하지 못하면 진행하지 말고, 결과를 이 문서에 적은 뒤 사용자에게 물어보세요.
5. 마켓플레이스 플러그인의 의존성도 확인합니다. 지금 쓰는 3개 플러그인(Material Theme UI Lite, Atom Material Icons, plantuml4idea)은 플랫폼만 필수로 요구합니다 ([마켓플레이스 플러그인](lightjet-marketplace-plugins.md)). 새 플러그인을 설치했다면 그 플러그인의 `plugin.xml`도 확인하세요.

### 2. 변경과 빌드

1. 위의 "제거하는 방법"대로 제외 목록에 이번 묶음을 추가합니다.
2. 빌드 스크립트가 컴파일되는지 확인합니다: `./bazel.cmd build //build:build`.
3. 설치 파일을 빌드합니다. 오래 걸리므로 백그라운드로 실행하고, 끝날 때까지 기다리세요. 걸린 시간을 기록에 남기세요.
   ```sh
   ./installers.cmd -Dintellij.build.target.os=current -Dintellij.build.target.arch=current
   ```
   결과물은 `out/idea-ce/artifacts/LightJet-262.11879.SNAPSHOT-aarch64.dmg`입니다. 종료 코드와 DMG 생성 시각을 확인하세요.
4. 빌드 로그에서 제외한 플러그인 때문에 생긴 오류나 경고(`unresolved`, `not found`, 제외한 모듈 이름)를 찾습니다.
5. 롤백할 수 있도록 DMG를 저장소 밖에 보관합니다: `~/LightJet-builds/lightjet-rN.dmg`.

### 3. 설치

1. LightJet을 종료합니다: `osascript -e 'tell application "LightJet" to quit'`. 프로세스가 남아 있으면 `pkill -f /Applications/LightJet.app/Contents/MacOS/idea`.
2. 설치합니다.
   ```sh
   hdiutil attach -nobrowse out/idea-ce/artifacts/LightJet-262.11879.SNAPSHOT-aarch64.dmg
   rm -rf /Applications/LightJet.app
   ditto "/Volumes/<마운트된 볼륨>/LightJet.app" /Applications/LightJet.app
   hdiutil detach "/Volumes/<마운트된 볼륨>"
   ```
3. JetBrains Toolbox는 LightJet을 IntelliJ IDEA Community로 인식해서 업데이트를 권합니다. 업데이트를 누르면 LightJet이 원본 IDEA로 바뀌므로 누르지 마세요. 사용자에게도 같은 내용을 알려 주세요.

### 4. 검증

아래 항목을 모두 확인하고, 결과를 "단계별 기록"에 적습니다.
확인하지 못한 항목은 건너뛴 이유와 함께 적습니다.

**A. 패키지 내용 (자동)**

- `ls /Applications/LightJet.app/Contents/plugins`에 이번 단계까지 제거한 폴더가 하나도 없습니다.
- 앞 단계의 목록과 비교해서, 이번 단계에서 뺀 것 말고는 사라진 폴더가 없습니다. 목록은 `~/LightJet-builds/lightjet-rN-plugins.txt`로 저장합니다.
- 패키지 크기를 기록합니다: `du -sh /Applications/LightJet.app`, DMG 크기.

**B. 실행 로그 (자동)**

`~/IdeaProjects/yometeku`를 열고, 시작 시간 알림이 뜬 뒤 `~/Library/Logs/JetBrains/IdeaIC2026.2/idea.log`의 이번 실행 부분을 확인합니다.

- ` ERROR `가 앞 단계보다 늘지 않았습니다. r0 시점의 로그에는 0개였습니다. 새로 생긴 오류는 모두 원인을 적습니다.
- 플러그인 로딩 문제가 없습니다. `PluginException`, `Problems found loading plugins`, `requires plugin`, `is not loaded`, `disabled because`를 검색합니다.
- 마켓플레이스 플러그인 3개가 로드됐습니다. `Loaded custom plugins` 줄에 세 플러그인이 모두 있어야 합니다.
- 제거한 플러그인 ID가 `Loaded bundled plugins` 줄에 없습니다.

**C. 기능 확인**

에이전트는 LightJet 화면을 조작하지 않습니다(사용자 결정, 2026-11-28). 클릭, 키 입력, 메뉴·대화상자 열기를 하지 않습니다. 화면 확인은 단계마다 사용자가 직접 합니다.
- 에이전트는 화면 없이 확인할 수 있는 것만 확인합니다: 실행 로그, `screencapture -x` 화면 사진, 앱 jar와 폴더 내용.
- 나머지 항목은 "사용자 확인"으로 남기고, **사용자 체크리스트**를 Markdown 문서 `docs/lightjet-checklists/rN.md`로 만듭니다. 항목마다 `- [ ]` 체크박스, 무엇을 보면 되는지, 어떻게 여는지(메뉴 경로, 단축키, 테스트 파일)를 적습니다. 위쪽에 설치된 앱 버전(태그), 테스트 폴더 여는 방법, 그리고 첫 항목으로 LightJet > About LightJet에서 빌드 날짜가 그 단계의 빌드 날짜인지 확인하는 항목을, 아래쪽에 문제가 있을 때 알려 줄 내용(무엇을 했고 무엇이 보였는지)을 적습니다. 매 단계의 유지 기능과 그 단계의 "단계별 확인"을 모두 넣습니다. 이 문서는 결과 문서 커밋에 함께 넣습니다.
- 테스트용 폴더는 `~/LightJet-builds/ui-check/`입니다(Git 저장소, Java·JSON·YAML·Shell·HTML·Markdown·`.puml` 파일 포함). 체크리스트는 이 폴더를 기준으로 씁니다.
- 다음 단계는 사용자가 체크를 마치고 확인해 준 뒤에 시작합니다.
- 예외: r5, r6, r7은 사용자 확인 없이 이어서 진행합니다(사용자 결정, 2026-11-28). 각 단계는 빌드, 설치, A, B, 화면 없이 할 수 있는 C만 하고 병합·태그한 뒤 바로 다음 단계로 넘어갑니다. r7이 끝나면 D 측정을 한 번 하고(r7과, 다시 빌드한 r0), 그 뒤 `docs/lightjet-checklists/r7.md` 하나에 r5–r7의 "단계별 확인" 항목을 모두 넣어 사용자가 확인합니다. 측정 전에 사용자가 T3 Code 외의 프로그램을 모두 종료합니다.

매 단계 확인하는 유지 기능:
- 폴더와 기존 프로젝트를 엽니다. 프로젝트 뷰, 탭, 키맵이 그대로입니다.
- Java, Markdown, JSON, YAML, Shell, HTML 파일에서 색상과 편집이 동작합니다.
- Find in Files와 Search Everywhere가 동작합니다.
- Java 심볼 이동과 Find Usages가 동작합니다.
- Git: 로그, 변경 비교, 커밋 대화상자, 브랜치 전환이 동작합니다. 테스트용 로컬 저장소에서 확인하세요.
- Terminal이 열리고, 프로젝트 폴더에서 시작합니다.
- Markdown 미리보기와 Mermaid 다이어그램이 보입니다.
- PlantUML 미리보기가 보입니다.
- Material Theme UI Lite 테마와 Atom Material Icons 아이콘이 적용되어 있습니다.
- GitHub 연동 메뉴가 있습니다.
- 시작 시간 알림이 뜹니다.

여기에 그 단계의 "단계별 확인" 항목을 더합니다.

**D. 측정 (자동)**

r3부터 r7까지는 단계마다 측정하지 않습니다(사용자 결정, 2026-11-28). 실행 간 편차가 크고 시간이 오래 걸리므로, r7을 마친 뒤 한 번만 측정해서 r0, r1, r2와 비교합니다. 그 전까지 단계별 기록의 D에는 "r7 이후로 미룸"이라고 적습니다. 아래는 그 측정 때 쓰는 방법입니다.

[측정 방법](lightjet-measurements.md#method)을 그대로 따릅니다. 화면을 건드리지 않는 상태에서 실행하세요.

```sh
docs/lightjet-measure.sh 6 ~/LightJet-builds/measure-rN
```

`lightjet-measurements.md`에 `## rN: <묶음 이름> (<날짜>)` 절을 추가합니다. 중앙값 표, 실행별 표, 앞 단계와 비교한 차이를 적습니다.
수치가 나빠졌거나 실행 간 편차가 크면 원인을 짐작하지 말고 그대로 적습니다.

### 5. 기록, 커밋, 태그

1. 제품 변경은 기능별로 나눠서 커밋합니다. 한 커밋에는 같은 목적의 플러그인만 넣습니다. 메시지는 `- <keyword>: <message>` 형식을 따릅니다. Claude 세션은 세션이 정한 Co-Authored-By 줄을 끝에 붙이고, Codex는 사용자의 Codex 규칙(`~/.codex/AGENTS.md`)에 따라 붙이지 않습니다. r1의 예:
   - `- feat: add LightJet bundled plugin exclusion list` (제외 목록 구조와 `check`만, 목록은 비어 있거나 첫 묶음만)
   - `- feat: remove IDE Features Trainer from LightJet`
   - `- feat: remove extra keymaps from LightJet`
   - `- feat: remove Performance Testing, Grazie and Copyright from LightJet`
   - `- feat: remove GitLab integration from LightJet`
   커밋은 변경하면서 바로 만들고, 빌드와 검증은 그 단계의 커밋을 모두 만든 뒤 한 번에 해도 됩니다. 검증에서 문제가 나오면 고친 내용을 새 커밋으로 추가합니다.
2. 이 문서의 "현재 상태" 표와 "단계별 기록"을 갱신하고, [측정 기록](lightjet-measurements.md)에 결과를 추가합니다. [번들 플러그인 목록](lightjet-bundled-plugins.md)에는 제거한 항목에 `rN에서 제거`를 덧붙입니다. 문서는 제품 변경과 따로 커밋합니다: `- docs: record rN plugin removal results`.
3. 다음 조건을 모두 만족하면 사용자에게 묻지 않고 병합, 태그, 푸시까지 진행합니다.
   - 의존성 검사가 `OK`입니다.
   - 빌드와 설치가 성공했습니다.
   - 검증 A, B를 통과했습니다. (D는 r7 이후 한 번만 합니다.)
   - 검증 C에서 에이전트가 확인한 항목 중 실패한 것이 없습니다. 화면 확인 항목은 "사용자 확인"으로 기록하고 마지막 보고의 체크리스트에 넣습니다. 이것은 실패로 보지 않습니다.

   하나라도 만족하지 않으면 병합하지 말고 멈춥니다. 단계 브랜치와 커밋은 그대로 두고, 무엇이 왜 실패했는지 보고합니다.
4. 병합하고 태그를 붙입니다.
   ```sh
   git switch lightjet-dev
   git merge --no-ff lightjet/remove-rN -m "- chore: merge rN plugin removal"
   git tag -a lightjet-rN -m "LightJet rN: <묶음 이름>. Removed: <모듈 목록>."
   git push origin lightjet-dev lightjet-rN
   ```
   r0 태그를 이번에 만들었다면 함께 푸시합니다: `git push origin lightjet-r0`.
5. 병합한 단계 브랜치는 지웁니다: `git branch -d lightjet/remove-rN`.
6. 마지막 보고에는 태그와 커밋 SHA, 제거한 플러그인, 패키지 크기, 검증 C 결과, 건너뛴 검증 항목, 그리고 사용자 체크리스트 문서의 경로를 적습니다. 사용자 확인에서 문제가 나오면 다음 단계 전에 처리합니다.

### 문제가 생기면

단계를 맡은 에이전트는 아래 어떤 경우에도 스스로 고치거나 묶음을 바꾸지 않습니다. 병합, 태그, 푸시를 하지 않고 멈춘 뒤, 무엇이 왜 실패했는지 보고합니다. 단계 브랜치와 커밋은 그대로 둡니다. 다음 처리는 사용자가 정합니다.

- 의존성 검사가 실패하면: 보고합니다. 사용자가 정하면, 그 플러그인을 이번 묶음에서 빼고 다음 단계로 미룹니다.
- 빌드가 실패하면: 오류 줄과 함께 보고합니다.
- 유지 기능이 깨지면: 보고합니다. 사용자가 정하면, 원인 플러그인을 찾을 때까지 묶음을 반으로 나눠 다시 빌드합니다. 찾은 플러그인은 남기고, 이유를 [번들 플러그인 목록](lightjet-bundled-plugins.md)에 적습니다.
- 앞 단계로 되돌리려면: `~/LightJet-builds/lightjet-r(N-1).dmg`를 다시 설치합니다. 코드는 `lightjet-r(N-1)` 태그에서 확인할 수 있습니다.
- 사용자 설정은 `~/Library/Application Support/JetBrains/IdeaIC2026.2`에 남습니다. 제거한 플러그인의 설정이 남아 있어도 문제가 되지 않으므로 지우지 마세요.

## 문제와 교훈

- **content-module 의존성 누락 (r6).** 의존성 스크립트는 다른 플러그인의 content-module 의존성을 놓칩니다. Artifact resolver 제거 후 설치 빌드가 `EssentialPluginMissingException: Missing essential plugins: com.intellij.java, com.intellij.java.ide`로 실패했습니다. Java의 `intellij.java.ui`가 resolver를 요구하므로 제거를 revert하고 유지했습니다. 설치 빌드의 essential-plugin 검사가 이를 발견했습니다.
  - r7에서 같은 일이 다시 생겼습니다. TODO 제거 후 `Plugin 'Java' (com.intellij.java) has dependency on 'intellij.platform.todo.backend' which is not installed`로 실패했습니다. 오류에는 첫 번째 누락만 나오므로, 소스에서 Java의 필수 content module(`java/plugin/resources/META-INF/plugin.xml`)과 그 `<dependencies>`를 확인해 Structural Search도 함께 되돌렸습니다. 플랫폼 플러그인을 빼기 전에는 `./tools/rg.cmd '<module name="<모듈>' --glob '*.xml'`로 누가 필수로 쓰는지 먼저 찾으세요.

- **옛 태그의 측정 스크립트 (r7 측정).** r0을 태그에서 다시 빌드해 측정할 때 그 체크아웃의 옛 `docs/lightjet-measure.sh`를 쓰면 idea.log 롤오버를 따라가지 못해 "no startup notification"으로 멈춥니다. 측정 스크립트는 항상 `git show lightjet-dev:docs/lightjet-measure.sh`로 꺼낸 최신본을 쓰세요.
- **긴 명령 완료 기록 (r4).** 긴 명령은 완료까지 기다리고 시작 시각과 종료 코드를 기록한 뒤 다음 작업으로 넘어갑니다.
- **ProjectStoreFactory 설치 로그 (r1–r4).** 설치 로그에 항상 `InstanceNotOverridableException` 4줄이 있으며, 앞 단계에도 나타나는 무해한 기록입니다.

앞 단계에서 겪은 문제입니다. 같은 실수를 하지 않도록 단계를 시작하기 전에 읽으세요. 새로 겪은 문제는 여기에 추가합니다.

- **제외 플러그인의 class version 규칙 (r2).** 첫 설치 빌드는 `verify_class_file_versions`에서 `Rule(path=plugins/java-coverage/lib/java-coverage-rt.jar, version=52)`가 파일과 맞지 않아 실패했습니다. 사용자 결정에 따라 `IdeaCommunityProperties.kt`의 `CE_CLASS_VERSIONS`에서 제외한 플러그인 폴더의 규칙을 빼도록 수정했습니다. JUnit, Gradle, Maven, Groovy의 이후 제거에도 적용됩니다. 재빌드는 성공했습니다.
- **종료 요청 -128 뒤 프로세스 확인 (r2).** `osascript` 종료 요청이 `사용자가 취소함. (-128)`을 반환해도 앱은 종료 중일 수 있습니다. 이전 실행은 14:45:56에 `IDE SHUTDOWN`을 기록했습니다. 종료 요청 뒤 `pgrep -f /Applications/LightJet.app/Contents/MacOS/idea`를 5초 간격으로 최대 60초 확인하고, 남아 있을 때만 해당 LightJet 프로세스를 종료한 뒤 다시 확인합니다. 측정 전 프로세스가 없는지 확인하며, -128만으로 실패로 판단하지 않습니다.

- **idea.log가 실행 도중 넘어감 (r1).** `idea.log`는 약 10MB가 되면 `idea.1.log`로 바뀌고 새 파일이 생깁니다. r1의 첫 측정은 3회째 실행에서 "no startup notification within 180s"로 멈췄습니다. 앱은 정상으로 떠 있었고(시작 시간 6.036초), 스크립트가 옛 줄 번호로 새 파일을 읽은 탓이었습니다. 지금은 `lightjet-measure.sh`가 이 경우를 처리합니다. 로그를 직접 볼 때도 `idea.1.log`를 함께 확인하고, 측정이 멈추면 앱이 정말 뜨지 않았는지부터 확인하세요. 멈춘 측정은 결과 폴더 이름을 바꿔 두고 처음부터 다시 실행합니다(6회 모두).
- **빌드 로그의 제외 모듈 이름은 문제가 아님 (r1).** 설치 파일 빌드 로그에 `intellij.vcs.git.performanceTesting`, `intellij.properties.copyright`처럼 제외한 플러그인 이름이 들어간 jar가 나옵니다. 남는 플러그인의 선택적 모듈이라 함께 패키지되고, 실행할 때 상대 플러그인이 없으면 로드되지 않습니다. 실행 로그에 ERROR나 로딩 문제가 없으면 넘어가도 됩니다.
- **설치 파일 빌드는 캐시 덕분에 짧음 (r1).** r1에서는 약 3분 30초가 걸렸습니다. 많이 걸리면 캐시가 깨진 것이니 기록해 두세요. 대신 DMG 수정 시각이 빌드 시작 뒤인지는 매번 확인합니다.
- **빠른 확인 방법 (r1).** 실행 로그의 `Loaded bundled plugins:` 줄을 쉼표로 나눈 개수가 제거한 플러그인 수만큼 줄어야 합니다(r0 62개 → r1 54개).
- **화면 확인의 한계 (r1–r3).** r1–r3는 화면 조작을 하지 않아 C의 대부분을 "건너뜀"으로 적었습니다. r1–r3에서 건너뛴 항목은 r3 앱에서 에이전트가 화면을 조작해 한 번에 확인했습니다(r3 기록 참고). 이 방식은 너무 오래 걸려, r4부터는 에이전트가 체크리스트를 쓰고 사용자가 단계마다 직접 확인합니다.
- **지시 충돌로 시작 전에 멈춤 (r2).** Codex 에이전트는 작업 지시와 문서나 `~/.codex/AGENTS.md`가 조금만 달라도 멈춥니다. r2에서 두 번 멈췄습니다: 커밋의 Co-Authored-By 줄(Codex 규칙은 금지), 그리고 "문제가 생기면"의 우회 절차(지시는 즉시 중단). 지시를 바꿀 때는 이 문서도 같이 맞추세요.
- **다른 LightJet 복사본이 열림 (r4).** 사용자가 r4를 확인할 때 비교용으로 남겨 둔 옛 앱(r0 빌드, 같은 번들 ID)이 열려, 지운 GitLab이 남아 있는 것처럼 보였습니다. 옛 복사본은 지웠습니다. 앱 복사본은 확인이 끝나면 지우고, 체크리스트 첫 항목에서 About의 빌드 날짜를 확인합니다.
- **hdiutil 경고.** `hdiutil attach/detach`가 deprecated 경고를 내지만 동작에는 문제가 없습니다.

## 단계별 기록

단계를 마칠 때마다 아래 형식으로 추가합니다.

```
### rN (<날짜>, 커밋 <sha>)

- 제거: <모듈 목록>
- 의존성 검사: OK
- 빌드: 성공, DMG <크기>, 패키지 <크기>
- 로그: ERROR <개수> (앞 단계 <개수>), 플러그인 로딩 문제 <없음/내용>
- 기능 확인: <통과 / 실패 항목과 내용 / 건너뛴 항목과 이유>
- 측정 중앙값: 시작 <초>, footprint <MB>, idle CPU <%> (앞 단계 대비 <차이>)
- 메모: <예상 밖의 일, 다음 단계에 넘길 것>
```

### r7 (2026-11-28, 커밋 18787531dd7f)

- 제거: `intellij.platform.execution.serviceView.plugin`. Structural Search와 TODO 제거 커밋은 revert함 (Java 필수 의존성). upstream `idea/2026.2.4` 유지.
- 의존성 검사: 누적 검사와 r7 단독 검사 모두 통과. 그러나 첫 설치 빌드(16:56:21–16:56:38)가 exit 1, `EssentialPluginMissingException: Missing essential plugins: com.intellij.java, com.intellij.java.ide` (Java가 `intellij.platform.todo.backend` 필요)로 실패. 위 문제와 교훈 참고.
- 빌드: Bazel 성공. 재설치 빌드 16:59:02 시작, exit 0, class version `errors=<empty list>`, `InstanceNotOverridableException` 4줄(무해). DMG 수정 17:01:29로 시작 이후.
- 크기: DMG 549,346,268 bytes (r6 550,007,774, -661,506 bytes), 앱 1644 MiB (`du -sk`, r6 1647, -3 MiB).
- A: `platform-execution-serviceView-plugin` 폴더만 제거. 33개. `~/LightJet-builds/lightjet-r7-plugins.txt`.
- B: ERROR 0 (r6 0), 로딩 문제 없음, 번들 33개 (r6 34), Marketplace 3개 로드. 빌드 날짜 07:59:00 GMT. 시작 시간 로그 8.556s (측정값 아님). `~/LightJet-builds/lightjet-r7-idea.log`.
- C: 실행 로그에 serviceView, structuralSearch, todo 관련 예외 없음. 테스트 파일 추가 없음.
- 두 번째 전체 스캔은 남음: `2026-11-28 17:03:00,758` UnindexedFilesScanner `Started scanning for indexing of [yometeku]. Reason: File type change: added - null, removed - null`.
- 사용자 확인: `docs/lightjet-checklists/r7.md`(r5–r7 통합) 모든 항목 통과 (2026-11-28).
- D: r0(태그에서 다시 빌드)과 함께 측정. 중앙값 r0 → r7: 시작 5.664 → 5.811 s (+2.6%, 편차 안), footprint 1,850 → 1,271 MB (-31.3%), idle CPU 4.58 → 4.10% (-10.5%). `docs/lightjet-measurements.md` 참고.
- 메모: r7의 마지막 단계(설치 이후)는 Codex가 설치 빌드 후 멈춰 Claude가 이어서 했습니다.

### r6 (2026-11-28, 커밋 2da6bd568904)

- 제거: `kotlin.plugin`, `intellij.compose.ide.plugin`. upstream `idea/2026.2.4` 유지. Artifact resolver 제거 커밋은 revert함 (Java 필수 의존성).
- 의존성 검사: 편집 전 검사 통과 (인계 결과). 스크립트의 content-module 한계는 위 문제와 교훈 참고.
- 빌드: Bazel 성공. 재설치 빌드 16:49:19–16:52:00 (2분 41초), exit 0, class version `errors=<empty list>`. DMG 수정 16:51:45로 시작 이후.
- 크기: DMG 550,007,774 bytes (r5 704,552,990, -154,545,216 bytes), 앱 1647 MiB (r5 2031, -384 MiB).
- A: Kotlin, compose-ide-plugin 폴더만 제거. resolver 유지. `~/LightJet-builds/lightjet-r6-plugins.txt`.
- B: ERROR 0 (r5 0), 로딩 문제 없음, 번들 34개 (r5 36), Marketplace 3개 로드. 빌드 날짜 07:49 GMT, yometeku 시작 완료 확인. `~/LightJet-builds/lightjet-r6-idea.log`.
- C: TextMate kotlin 문법과 `.kt` 등록 확인. package.json에는 `.kts` 선언이 없어 실제 색상은 사용자 확인. 실패 없음. `sample.kt`, `build.gradle.kts` 추가.
- 두 번째 전체 스캔은 남음: `2026-11-28 16:52:27,738` UnindexedFilesScanner `Started scanning for indexing of [yometeku]. Reason: File type change: added - null, removed - null`.
- 건너뜀: UI 동작·편집·색상은 사용자 결정으로 r7 통합 체크리스트에 넘김. r6 체크리스트 없음. `.kt`/`.kts` TextMate 색상 및 유지 기능 확인 필요.
- D: r7 이후로 미룸. 측정 스크립트 실행 안 함. LightJet 종료 및 프로세스 없음 확인.

### r5 (2026-11-28, 커밋 99dd6a4540dd)

- 제거: `intellij.groovy`, `intellij.groovy.live.templates`, `intellij.groovy.scripting`, `intellij.properties`. upstream `idea/2026.2.4` 유지.
- 의존성 검사: 누적 및 r5 단독 검사 통과 (인계된 완료 결과).
- 빌드: Bazel 성공, 설치 빌드 16:36:05–16:39:27 (3분 22초), exit 0, class version errors empty. DMG 수정 16:39:05로 시작 이후.
- 크기: DMG 704,552,990 bytes (r4 715,859,110, -11,306,120 bytes), 앱 2031 MiB (r4 2075, -44 MiB).
- A: 지정한 네 폴더만 제거됨. `~/LightJet-builds/lightjet-r5-plugins.txt`.
- B: ERROR 0 (r4 0), 플러그인 로딩 문제 없음, 번들 36개 (r4 40), Marketplace 3개 로드. 16:36 빌드, yometeku 열기와 시작 완료 확인. `~/LightJet-builds/lightjet-r5-idea.log`.
- C: TextMate groovy 번들의 문법 파일 및 `.groovy`/`.gradle` 확장자 등록 확인. 유지 플러그인 로드 확인. 실패 없음. ui-check에 `sample.groovy`, `build.gradle`, `sample.properties` 추가.
- 건너뜀: 모든 UI 조작 검증은 사용자 결정에 따라 r6 체크리스트로 넘김. r6에서 Groovy/Gradle 색상, Properties 열기·편집·색상 방식을 포함하여 확인. r5 체크리스트는 만들지 않음.
- D: r7 이후로 미룸 (사용자 결정). 성능 측정 건너뜀.
- 메모: 새로운 문제 없음. 종료 요청 -128 뒤 프로세스 없음 확인. 사용자 설정 변경 없음.

### r4 (2026-11-28, 커밋 79208783964d)

- 제거: `intellij.junit`, `intellij.testng`. Test Runner는 유지했습니다.
- 의존성 검사: 누적 및 r4 단독 검사 통과 (인계된 완료 결과).
- 빌드: Bazel 및 설치 빌드 성공 (인계 결과). 설치 16:11:30–16:14:35, 3분 5초, exit 0, class version errors empty. DMG 생성 16:14:19로 시작 이후입니다. 빌드는 반복하지 않았습니다.
- 크기: DMG 715,859,110 bytes (r3 717,681,891, -1,822,781 bytes), 앱 2075 MiB (r3 2081, -6 MiB).
- A: 폴더 비교에서 `junit`, `testng`만 제거됨. `~/LightJet-builds/lightjet-r4-plugins.txt`.
- B: ERROR 0 (r3 0), 플러그인 로딩 문제 없음, 번들 40개 (r3 42), Marketplace 3개 로드. yometeku 열기 및 시작 완료 기록 확인. `~/LightJet-builds/lightjet-r4-idea.log`.
- C: 로그와 폴더에서 Java, Git, Terminal, Markdown, Mermaid, GitHub, Test Runner 및 Marketplace 플러그인 유지 확인. 실패 없음. 화면 조작은 하지 않았으며 UI 항목은 [사용자 확인](lightjet-checklists/r4.md)으로 남겼습니다.
- D: r7 이후로 미룸. 성능 측정은 건너뜀 (사용자 결정).
- 종료 요청 -128 이후 LightJet 프로세스가 없음을 확인했습니다. 사용자 설정은 변경하지 않았습니다.

### r3 (2026-11-28, 커밋 8f969c725a2c)

- 제거: `intellij.android.gradle.declarative.lang.ide`, `intellij.android.gradle.dsl`, `intellij.gradle.java.plugin`, `intellij.gradle.plugin`, `intellij.maven.plugin`, `intellij.repository.search`. Artifact resolver는 유지했습니다.
- 의존성 검사: 누적 검사는 r1/r2 폴더만 missing, 필수 의존성 오류 없음. r3 단독 검사 OK.
- 빌드: Bazel 성공, 설치 빌드 exit 0. 15:06:06경 시작, 로그 마지막 작업 15:09:44 (약 3분 38초). class version 검사 errors empty. DMG 717,681,891 bytes (r2 800,660,164, -82,978,273 bytes), 앱 2081 MiB (r2 2350, -269 MiB). DMG 생성 시각이 빌드 시작 이후임을 확인했습니다. 로그 `~/LightJet-builds/r3-installer.log`.
- A: 폴더 비교에서 지정한 6개만 제거됨. `~/LightJet-builds/lightjet-r3-plugins.txt`.
- B: ERROR 0 (r2 0), 플러그인 로딩 문제 없음, 번들 42개 (r2 48), Marketplace 3개 로드. 프로젝트 열기와 시작 시간 기록 확인. `~/LightJet-builds/lightjet-r3-idea.log`.
- C: 로그에 Gradle/Maven 가져오기 알림·도구 창 관련 줄 없음. 유지 플러그인 로드 확인. 실패 항목 없음.
  - 건너뜀: 프로젝트 뷰·탭·키맵, 파일 편집·색상(build.gradle/pom.xml 포함), 검색, Java 이동·Find Usages, Git UI, Terminal 위치, Markdown/Mermaid/PlantUML 미리보기, 테마·아이콘, GitHub 메뉴, 알림 화면과 Gradle/Maven 도구 창의 실제 부재. 앱 클릭·입력·메뉴 조작 금지로 확인하지 않았습니다.
- D: r7 이후로 미룸 (사용자 결정). 진행 중인 측정 스크립트를 종료하고 부분 결과를 `~/LightJet-builds/measure-r3-skipped`로 보존했습니다. 중앙값으로 사용하지 않습니다. LightJet 종료 후 프로세스가 없음을 확인했습니다.
- 메모: 새로운 문제 없음. 종료 요청 -128 후 앱이 종료되어 강제 종료는 필요하지 않았습니다.
- 화면 확인 (r3 앱, 에이전트 조작, r1–r3 건너뜀 항목 포함): 테스트 저장소 `~/LightJet-builds/ui-check`에서 확인했습니다.
  - 통과: 프로젝트 뷰·탭, Go to File, Search Everywhere, Java 색상(SDK 미설정 경고는 테스트 프로젝트 탓), Go to Declaration, Find Usages, Find in Files(3개 파일 3건), JSON/YAML/Shell/HTML 색상, Terminal 시작 위치, Git 커밋·로그·Diff·브랜치 전환, Settings > Keymap(Eclipse·Visual Studio·NetBeans 없음), `.puml` PlantUML 미리보기, Markdown 미리보기와 Mermaid, 시작 시간 알림, Gradle/Maven 도구 창 없음, Help에 Features Trainer 없음, Git 메뉴에 GitHub 있음, Atom 아이콘.
  - 참고: Coverage 도구 창은 플랫폼 모듈 `intellij.platform.coverage`가, 시작 화면 Learn 탭은 플랫폼(`LearnIdeWelcomeTab`)이 제공하므로 남는 것이 맞습니다. Markdown 안의 PlantUML 코드 블록은 원문으로 보이는데 회귀가 아닙니다. "Shortcuts conflicts" 알림은 upstream 동작입니다.
  - 사용자 확인: Material Theme UI Lite 테마 적용. 사용자가 확인했습니다(통과).

### r2 (2026-11-28, 커밋 8f37be7c3e68)

- 제거: `intellij.java.byteCodeViewer`, `intellij.java.decompiler`, `intellij.java.i18n`, `intellij.java.coverage`, `intellij.eclipse`, `intellij.javaFX.community`
- 의존성 검사: OK. `./bazel.cmd build //build:build` 성공(앞선 작업 결과).
- 빌드: 재실행 성공(exit 0). 14:40:06 KST 시작, 14:43 DMG 생성. DMG 800,660,164 bytes (r1 804,593,858 bytes), `~/LightJet-builds/lightjet-r2.dmg`에 보관. 로그 `~/LightJet-builds/r2-installer.log`.
- 패키지 내용: 이번 단계의 6개 폴더만 제거됨. 앱 2363 → 2350 MiB, lib 791 MiB 유지, plugins 1396 → 1383 MiB(앞선 작업 결과).
- 로그: ERROR 0 (r1 0), 로딩 문제 없음. 번들 플러그인 54 → 48, Marketplace 3개 로드됨. 측정 6회도 각각 ERROR 0, 플러그인 로딩 문제 검색 결과 없음.
- 기능 확인:
  - 통과(로그): yometeku 프로젝트 열기와 시작 시간 기록. Java 및 유지 플러그인 로드 확인. 실제 UI 동작을 검증한 결과는 아닙니다.
  - 건너뜀: 프로젝트 뷰·탭·키맵, Java/Markdown/JSON/YAML/Shell/HTML 편집과 색상, Find in Files/Search Everywhere, Java 심볼 이동/Find Usages, 소스 없는 라이브러리의 스텁 표시, Git 로그/비교/커밋/브랜치, Terminal 시작 위치, Markdown/Mermaid/PlantUML 미리보기, 테마·아이콘 적용, GitHub 메뉴, 시작 알림의 화면 표시. 이번 작업은 앱 클릭·입력·메뉴·대화상자 조작을 금지하므로 확인하지 않았습니다. 사용자 확인이 필요합니다.
- 측정 중앙값(2–6회): 시작 5.038초, JVM→프로젝트 1.507초, footprint 1591MB, RSS 1863MB, heap 458/868MB, idle CPU 4.13%. r1 대비 -0.772초, -0.382초, +157MB, +96MB, -6/+100MB, +0.03%p. [측정 기록](lightjet-measurements.md) 참고.
- 메모: 기존 실패 측정 폴더는 이름을 바꿔 보존하고 6회 모두 새로 실행했습니다. 메모리는 증가했고 실행 간 편차가 있으며 원인은 확인하지 않았습니다. C 실패 항목 없음, 조작이 필요한 항목은 건너뜀.

### r1 (2026-11-28, 커밋 9cbe69121890)

- 제거: `intellij.featuresTrainer`, `intellij.keymap.eclipse`, `intellij.keymap.visualStudio`, `intellij.keymap.netbeans`, `intellij.performanceTesting`, `intellij.grazie`, `intellij.copyright`, `intellij.vcs.gitlab`
- 의존성 검사: OK
- 빌드: 성공. 설치 파일 빌드 약 3분 30초(02:59:49–03:03:15), DMG 767MB, 패키지 2.3GB(`du -sh`). r0의 패키지 크기는 기록이 없습니다.
- 패키지 내용: 플러그인 폴더 62개 → 54개. 사라진 폴더는 이번 단계의 8개뿐입니다.
- 로그: ERROR 0 (앞 단계 0). 플러그인 로딩 문제 없음. 마켓플레이스 플러그인 3개 로드됨. `Loaded bundled plugins` 62개 → 54개, 제거한 플러그인 없음. 측정 6회 실행의 로그도 모두 ERROR 0.
- 기능 확인
  - 통과: yometeku 프로젝트가 열리고 프로젝트 뷰가 보입니다. Material Theme UI Lite 테마, Atom Material Icons 아이콘, 시작 시간 알림(10.828s), 사이드바의 GitHub 도구 창 아이콘을 화면으로 확인했습니다.
  - 통과: 앱의 jar에 남은 키맵은 `$default`, Mac, macOS, Emacs, Sublime이고 Eclipse, Visual Studio, NetBeans는 없습니다.
  - 건너뜀: 시작 화면의 Learn 탭, Help 메뉴, Settings > Keymap 화면, 파일 편집, 검색, Git, Terminal, Markdown/Mermaid/PlantUML 미리보기. 사용자가 화면을 쓰고 있어 메뉴와 대화상자를 조작하지 않았습니다. 사용자에게 확인을 부탁합니다. (r3 앱에서 확인함, r3 기록 참고)
- 측정 중앙값(2–6회): 시작 5.810초, footprint 1,434MB, idle CPU 4.10% (r0 대비 -0.427초, -283MB, -0.06%p). 자세한 값은 [측정 기록](lightjet-measurements.md)에 있습니다.
- 메모: 첫 측정은 idea.log가 넘어가면서 3회째에 멈췄습니다. 스크립트를 고치고 6회를 처음부터 다시 측정했습니다("문제와 교훈" 참고).
