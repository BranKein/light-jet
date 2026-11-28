# IntelliJ IDEA Community 2026.2.4 번들 플러그인

기준 소스는 `idea/2026.2.4` 태그의 `32cd543bd4ee`입니다.

Community 빌드에서 번들 대상으로 선언한 목록입니다.
일부 내부 구성요소는 설정 화면에 다른 이름으로 표시되거나 나타나지 않을 수 있습니다.
실제 패키지의 구성과 기본 활성화 상태는 설치 후 확인해야 합니다.
JetBrains에서 배포하는 설치본은 구성이 다를 수 있습니다.

## 체크 방법

- **유지**하려면 `[x]`로 바꾸세요.
- **제거**하려면 줄 끝에 **제거**라고 적으세요.
- **보류**하려면 그대로 두세요.

실제로 제거할 때는 남길 기능이 해당 모듈에 의존하는지 먼저 확인합니다.
제거 순서와 검증 방법은 [제거 계획](lightjet-plugin-removal.md)에 있습니다.

## 개발용과 평소 사용용

아래 체크 상태는 평소 사용용 `light-jet` 기준입니다. 첫 빌드에서는 두 제품 모두 Java와 Java IDE customization을 유지합니다. 개발용 `light-jet-dev`는 DevKit Runtime도 유지합니다.

## 플랫폼 기본 구성

목록을 정의하는 소스 파일입니다. [ProductModulesLayout.kt](../platform/build-scripts/src/org/jetbrains/intellij/build/productLayout/ProductModulesLayout.kt)

- [ ] **DevKit Runtime** (`intellij.dev`). PSI로 코드 구조를 살펴보고 IDE 플러그인을 개발할 때 쓰는 도구입니다. 개발용은 유지. **제거**
- [ ] **Artifact resolver** (`intellij.java.aetherDependencyResolver.plugin`). 다른 기능에 필요한 Maven 라이브러리를 찾아 내려받습니다. **유지 (Java가 필요로 함, r6에서 확인)**
- [x] **JCEF** (`intellij.jcef.plugin`). IDE 안에서 Chromium으로 웹 화면을 표시합니다. Markdown 미리보기와 에이전트 패널에 필요한지 확인해야 합니다.
- [x] **Shared libraries** (`intellij.libraries.misc.plugin`). OpenCSV와 Commons Text 같은 공용 라이브러리를 제공합니다. 제거 전에 의존성을 확인해야 합니다.
- [x] **Bookmarks** (`intellij.platform.bookmarks.plugin`). 파일이나 줄을 북마크로 저장해 빠르게 다시 이동할 수 있게 합니다.
- [x] **Grid Core** (`intellij.grid.core.plugin`). CSV 등 표 형식 데이터를 표시하는 공용 구성요소입니다. 제거 전에 의존성을 확인해야 합니다.
- [x] **Navigation Bar** (`intellij.platform.navbar.plugin`). 프로젝트에서 현재 파일의 위치를 보여 주고 다른 폴더나 파일로 이동하게 해 줍니다.
- [ ] **Test Runner** (`intellij.platform.testRunner.plugin`). 테스트 결과를 보여 주고 실패한 테스트로 이동하게 해 줍니다. **제거** → 제거 불가. 필수 플러그인인 Java IDE customization이 필수로 의존합니다 ([제거 계획](lightjet-plugin-removal.md)).
- [x] **Recent Files** (`intellij.platform.recentFiles.plugin`). 최근에 사용한 파일과 위치를 다시 엽니다.
- [ ] **Structural Search** (`intellij.platform.structuralSearch.plugin`). 코드 구조를 기준으로 패턴을 검색하고 바꿉니다. **유지 (Java가 필요로 함, r7에서 확인)**
- [x] **Structure View** (`intellij.platform.structureView.plugin`). 현재 파일의 함수, 클래스, 문서 섹션 등을 목록으로 보여 줍니다.
- [ ] **Services** (`intellij.platform.execution.serviceView.plugin`). Services 창에서 서비스와 지원되는 실행 구성을 보여 줍니다. **제거** (r7에서 제거)
- [ ] **TODO** (`intellij.platform.todo.plugin`). 프로젝트 파일의 TODO 주석을 모아 보여 줍니다. **유지 (Java가 필요로 함, r7에서 확인)**
- [x] **Agent Client Protocol** (`intellij.platform.acp.plugin`). 코딩 에이전트 연동에 쓰는 ACP를 지원합니다. 제거 전에 에이전트 패널의 연동 방식을 확인해야 합니다.
- [x] **Images** (`intellij.platform.images`). IDE에서 이미지 파일을 열고 미리 볼 수 있게 합니다.

## IntelliJ IDEA 추가 구성

목록을 정의하는 소스 파일입니다. [BaseIdeaProperties.kt](../platform/build-scripts/src/org/jetbrains/intellij/build/BaseIdeaProperties.kt)

- [x] **Java** (`intellij.java.plugin`). Java 편집, 자동완성, 코드 검사, 리팩터링, 실행 및 디버깅을 지원합니다.
- [x] **Java IDE customization** (`intellij.java.ide.customization`). IDE에 Java 전용 설정과 동작을 추가합니다. 현재 제품에서 필수입니다.
- [ ] **Copyright** (`intellij.copyright`). 파일에 저작권 문구를 넣거나 갱신합니다. **제거** (r1에서 제거)
- [ ] **Properties** (`intellij.properties`). Java의 .properties 파일과 리소스 번들을 편집할 때 사용합니다. **제거** (r5에서 제거)
- [x] **Terminal** (`intellij.terminal`). IDE 안에서 셸을 열고 명령을 실행합니다.
- [x] **TextMate Bundles** (`intellij.textmate.plugin`). TextMate 문법을 사용해 여러 언어의 코드에 색상을 입힙니다.
- [x] **EditorConfig** (`intellij.editorconfig.plugin`). .editorconfig에 지정된 들여쓰기 등 편집 규칙을 적용합니다.
- [x] **Configuration Script** (`intellij.configurationScript`). 지원하는 설정 파일에서 프로젝트 설정을 읽습니다.
- [x] **JSON** (`intellij.json`). JSON 문법 강조, 유효성 검사, 자동완성을 제공합니다.
- [x] **YAML** (`intellij.yaml`). YAML 문법 강조, 유효성 검사, 자동완성을 제공합니다.
- [x] **HTML Tools** (`intellij.html.tools`). 태그 입력 등 HTML 편집 작업을 돕습니다.
- [ ] **Artifacts Repository Search** (`intellij.repository.search`). 빌드 파일에 추가할 라이브러리를 저장소에서 검색합니다. **제거** (r3에서 제거)
- [ ] **Maven** (`intellij.maven.plugin`). Maven 프로젝트를 가져오고 Maven 작업과 의존성을 관리합니다. **제거** (r3에서 제거)
- [ ] **Gradle** (`intellij.gradle.plugin`). Gradle 프로젝트를 가져오고 Gradle 작업을 실행합니다. **제거** (r3에서 제거)
- [ ] **Declarative Gradle language** (`intellij.android.gradle.declarative.lang.ide`). 선언형 Gradle 설정 파일의 편집을 지원합니다. **제거** (r3에서 제거)
- [ ] **Android Gradle DSL** (`intellij.android.gradle.dsl`). IDE가 Android 프로젝트의 Gradle 설정을 해석할 수 있게 합니다. **제거** (r3에서 제거)
- [ ] **Gradle for Java** (`intellij.gradle.java.plugin`). Gradle 연동에 Java 프로젝트 지원을 추가합니다. **제거** (r3에서 제거)
- [x] **Git** (`intellij.vcs.git`). Git 상태, 로그, 변경 비교, 커밋, 브랜치 작업을 지원합니다.
- [x] **Commit dialog** (`intellij.vcs.git.commit.modal`). Git 커밋을 별도 대화상자에서 진행할 수 있게 합니다.
- [x] **GitHub** (`intellij.vcs.github`). GitHub의 Pull Request 등을 IDE에서 처리할 수 있게 합니다.
- [ ] **GitLab** (`intellij.vcs.gitlab`). GitLab의 Merge Request 등을 IDE에서 처리할 수 있게 합니다. **제거** (r1에서 제거)
- [ ] **Groovy scripting** (`intellij.groovy.scripting`). Groovy 스크립트 파일을 지원합니다. **제거** (r5에서 제거)
- [ ] **Groovy** (`intellij.groovy`). Groovy 문법 강조, 자동완성, 코드 분석을 제공합니다. **제거** (r5에서 제거)
- [ ] **Groovy live templates** (`intellij.groovy.live.templates`). 짧은 키워드를 Groovy 코드 조각으로 펼쳐 줍니다. **제거** (r5에서 제거)
- [ ] **JUnit** (`intellij.junit`). JUnit 테스트로 이동하거나 IDE에서 실행할 수 있게 합니다. **제거** (r4에서 제거)
- [ ] **TestNG** (`intellij.testng`). TestNG 테스트로 이동하거나 IDE에서 실행할 수 있게 합니다. **제거** (r4에서 제거)
- [ ] **Java internationalization** (`intellij.java.i18n`). Java 코드의 문자열을 번역용 리소스 번들로 추출하는 작업을 돕습니다. **제거** (r2에서 제거)
- [ ] **Bytecode Viewer** (`intellij.java.byteCodeViewer`). 컴파일된 클래스의 JVM 바이트코드를 보여 줍니다. **제거** (r2에서 제거)
- [ ] **Java Coverage** (`intellij.java.coverage`). 테스트나 커버리지 실행 중 어떤 Java 코드가 실행됐는지 보여 줍니다. **제거** (r2에서 제거)
- [ ] **Java Decompiler** (`intellij.java.decompiler`). 컴파일된 클래스 파일을 읽을 수 있는 Java 코드로 보여 줍니다. **제거** (r2에서 제거)
- [ ] **Eclipse integration** (`intellij.eclipse`). Eclipse 프로젝트 설정을 가져옵니다. **제거** (r2에서 제거)
- [x] **Shell Script** (`intellij.sh.plugin`). 셸 스크립트 편집을 지원합니다. IDE에서 셸을 여는 기능은 Terminal이 담당합니다.
- [x] **Markdown** (`intellij.markdown`). Markdown 편집과 렌더링된 미리보기를 제공합니다.
- [x] **Mermaid** (`intellij.mermaid`). 지원되는 미리보기에서 Mermaid 다이어그램을 그립니다.
- [x] **MCP Server** (`intellij.mcpserver`). 외부 MCP 클라이언트가 IDE 도구를 사용할 수 있게 합니다.
- [x] **WebP** (`intellij.webp`). WebP 이미지 파일을 지원합니다.
- [ ] **Grazie** (`intellij.grazie`). 지원하는 텍스트의 맞춤법, 문법, 문체를 검사합니다. **제거** (r1에서 제거)
- [ ] **IDE Features Trainer** (`intellij.featuresTrainer`). IDE 기능을 직접 따라 해 볼 수 있는 튜토리얼을 제공합니다. **제거** (r1에서 제거)
- [ ] **TOML** (`intellij.toml`). TOML 파일 편집을 지원합니다.
- [ ] **Kotlin** (`kotlin.plugin`). Kotlin 편집, 자동완성, 코드 검사, 리팩터링, 실행 구성을 지원합니다. **제거** (r6에서 제거)
- [ ] **Eclipse keymap** (`intellij.keymap.eclipse`). Eclipse 방식의 키보드 단축키를 제공합니다. **제거** (r1에서 제거)
- [ ] **Visual Studio keymap** (`intellij.keymap.visualStudio`). Visual Studio 방식의 키보드 단축키를 제공합니다. **제거** (r1에서 제거)
- [ ] **NetBeans keymap** (`intellij.keymap.netbeans`). NetBeans 방식의 키보드 단축키를 제공합니다. **제거** (r1에서 제거)
- [ ] **Performance Testing** (`intellij.performanceTesting`). 스크립트로 IDE 작업을 반복 실행해 성능을 측정합니다. **제거** (r1에서 제거)
- [ ] **Compose IDE support** (`intellij.compose.ide.plugin`). Compose 개발에 필요한 IDE 도구를 제공합니다. **제거** (r6에서 제거)

## Community 제품 추가 구성

목록을 정의하는 소스 파일입니다. [IdeaCommunityProperties.kt](../build/src/org/jetbrains/intellij/build/IdeaCommunityProperties.kt)

- [ ] **JavaFX** (`intellij.javaFX.community`). JavaFX 프로젝트와 FXML 편집을 지원합니다. **제거** (r2에서 제거)
