# strand-support-load

nio와 netty 전송을 실제 소켓 위에서 비교하는 부하 하네스(#422, 스펙 #430). 배포하지 않는 모듈이며 JMH 기반 `strand-support-benchmark`(core 내부 증가율)와 분리되어 있다.

고용량 트래픽을 어디까지 견디는지 재는 방법은 [고용량 시험 절차](#고용량-시험-절차)에 있다(#604).

서버(nio 또는 netty)와 부하 생성기는 **별도 프로세스**로 뜬다. 부하 생성기 코드 경로는 서버 전송과 무관하게 고정(기본 nio 클라이언트)이라 **서버 전송이 유일한 변수**다. 측정 때마다 두 프로세스를 새로 띄우고, 끝나면 정리한다(남는 프로세스가 없다).

## 빠른 시작: 핵심 행렬 재현

필요한 것: JDK 25(빌드 toolchain), `keytool`(JDK에 포함), `kill`(쓰기 정체 시나리오). 서버와 부하 생성기가 코어를 다투지 않도록 코어가 넉넉한 머신에서 돌린다.

```
./gradlew :strand-support-load:installDist
LOAD=strand-support-load/build/install/strand-support-load/lib
java -cp "$LOAD/*" io.github.ppzxc.strand.support.load.LoadCli matrix --output core-matrix.json
java -cp "$LOAD/*" io.github.ppzxc.strand.support.load.LoadCli table --input core-matrix.json
```

`matrix`는 핵심 행렬 8셀(연결 {1, 100} × 본문 {64B, 1KiB} × {nio, netty} × TLS 켬)을 한 명령으로 돌린다. 셀마다

1. 폐쇄형 포화로 처리량 상한을 재고,
2. 같은 셀 포화 처리량(반복 중앙값)의 50%와 80% 도착률 개방형으로 지연을 잰다.

기본은 워밍업 30초, 측정 60초, 3회 반복이라 전체에 한 시간 안팎이 걸린다(셀 8 × 시나리오 3 × 반복 3 × 약 100초). 먼저 `--warmup 3s --measure 8s --repetitions 3`처럼 줄여 형태를 확인하고, 근거로 쓸 수치는 기본값으로 잰다. `--plan`은 돌리지 않고 셀 목록만 JSON으로 낸다. `--extended`는 연결 1,000·본문 64KiB·평문 대조군을 더한 확장 행렬이다. `--connections-list 1,100`, `--bodies-list 64,1024`, `--transports nio,netty`로 일부 셀만 고를 수 있다.

## 명령

| 명령 | 하는 일 |
|---|---|
| `run` | 한 설정을 측정한다(아래 옵션) |
| `matrix` | 핵심 행렬 8셀(또는 `--extended`)을 한 번에 측정한다 |
| `overload` | 한계의 50%, 110%, 50%를 같은 연결에서 이어서 돌리고 회복 시간과 판정을 낸다 |
| `table --input <json>` | `matrix`나 `overload` 결과 JSON에서 Markdown 표를 만든다 |
| `stall` | 읽기를 멈춘 상대를 붙여 서버 메모리 증가와 감지 시간·원인을 잰다 |
| `soak` | 일정 부하로 오래 돌며 자원 추이와 ByteBuf 누수를 보고 판정을 낸다(기본 1시간, `--long` 8시간) |

| 종료 코드 | 뜻 | 결과 파일 |
|---|---|---|
| 0 | 성공. `overload`와 `soak`은 판정이 "통과"일 때만 0이다 | 남긴다 |
| 1 | `overload`와 `soak`의 판정이 "위반"이나 "판정 불가"다 | **전체 결과를 남긴다** |
| 1 | 실행 실패다(프로세스 비정상 종료, `stall`의 감지 실패 등) | 그때까지 끝난 측정이 있으면 남긴다([중간에 실패한 실행](#중간에-실패한-실행)) |
| 2 | 설정 오류다 | 남기지 않는다 |

### `run` 옵션

| 옵션 | 기본값 | 설명 |
|---|---|---|
| `--transport` | `nio` | 서버 전송: `nio`, `netty` |
| `--connections` | 1 | 연결 수 |
| `--body-bytes` | 64 | 요청·응답 본문 크기를 같은 값으로 정한다 |
| `--request-bytes` / `--response-bytes` | 64 / 64 | 요청과 응답의 본문 크기를 따로 정한다. `--body-bytes`와 함께 쓸 수 없다 |
| `--inflight` | 8 | `closed`에서 연결마다 유지하는 동시 요청 수 |
| `--load-model` | `closed` | `closed`(폐쇄형 포화, 처리량 상한) 또는 `open`(개방형 고정 도착률, 지연) |
| `--rate` | | `open`에서 필수. 요청/초 또는 포화 처리량 비율(`50%`, `80%`) |
| `--saturation` | (직접 잰다) | `--rate`가 비율일 때 기준으로 쓸 포화 처리량(요청/초). 주면 포화 측정을 건너뛴다 |
| `--request-limit` | (자동) | 연결당 요청 한도. `overload`에서는 `--saturation`과 함께만 쓴다 |
| `--warmup` / `--measure` | 30s / 60s | 워밍업과 측정 시간(`500ms`, `30s`, `2m`) |
| `--repetitions` | 3 | 반복 횟수. 중앙값과 범위를 `summary`에 낸다 |
| `--plaintext` | (TLS 켬) | 평문 대조군(아래) |
| `--binding` / `--loadgen-transport` | `tcp` / `nio` | netty WebSocket 비교용. `--binding websocket`은 양쪽 netty가 필요하다 |
| `--loadgens` | 1 | 부하 생성기 수. 연결 수와 도착률을 나눠 맡는다. `--loadgen-launcher`를 여러 번 쓰면 그 개수가 기본값이다 |
| `--server-host` | 루프백 | 서버가 들을 주소(아래 [머신 나누기](#서버와-부하-생성기를-다른-머신에-두기)) |
| `--server-launcher` / `--loadgen-launcher` | | 서버와 부하 생성기를 시작하는 명령 앞에 붙일 실행 명령(예: `"ssh hostB"`) |
| `--jfr` / `--profile-dir` | 끔 / `strand-load-profiles` | 프로세스별 JFR 기록을 남긴다. 원격 머신에는 이 디렉터리가 미리 있어야 한다 |
| `--async-profiler <lib>` | 끔 | 선택 사항. `libasyncProfiler` 경로를 주면 프로세스별 프로파일을 남긴다 |
| `--output` | 표준 출력 | 결과 JSON 경로 |

본문 크기의 상한은 1,048,556바이트다. 프레임 하나가 규격의 `max_frame_size` 상한 1MiB에 들어가야 하기 때문이다. 넘으면 실행하지 않고 설정 오류로 끝난다.

`matrix`, `overload`, `soak`도 부하 생성기와 머신 옵션을 받는다. `matrix`에서는 `--connections-list`의 모든 값이 부하 생성기 수 이상이어야 한다.

## 방향

방향은 서버를 기준으로 부른다. `matrix --directions in,out,both`를 주면 본문 크기마다 방향별로 잰다. 주지 않으면 기존 8셀 그대로다.

| 방향 | 요청 본문 | 응답 본문 | 보는 것 |
|---|---|---|---|
| `in` | N바이트 | 64바이트 | 서버의 수신 경로 |
| `out` | 64바이트 | N바이트 | 서버의 송신 경로와 쓰기 대기열 |
| `both` | N바이트 | N바이트 | IN과 OUT이 서로를 늦추는 정도 |

결과의 `inBodyBytesPerSecond`와 `outBodyBytesPerSecond`는 방향별 초당 **본문** 바이트다. 프레임 헤더와 TLS 비용은 들어 있지 않으므로 회선 사용량은 이보다 크다. 부하 생성기는 응답 상태와 본문 길이가 모두 맞는 것만 성공으로 센다.

## 한계 찾기

`matrix --find-limit`와 `overload`는 폐쇄형 부하의 연결당 동시 요청 수를 8부터 두 배씩, 최대 1,024까지 늘린다. 동시 요청 수가 적어서 나온 낮은 값을 한계로 착각하지 않기 위해서다.

- 각 단계는 워밍업 5초(`--search-warmup`), 측정 15초(`--search-measure`)다.
- 지금까지의 최댓값보다 5% 이상 오르지 않은 단계가 두 번 이어지면 멈춘다.
- 처리량이 가장 높았던 단계를 `--measure`와 `--repetitions`로 다시 재고, 그 중앙값을 한계로 쓴다. `matrix`의 50%와 80% 지연도 이 한계가 기준이다.
- 단계별 동시 요청 수와 처리량은 `limitSearch.steps`(`overload`는 `limit.search.steps`)에 남는다. 한계를 찾지 못해도 머신 조건(`machines`, `sharedHost`)이 같은 곳에 남는다.

다음 경우에는 한계를 찾지 못한 것이다. 이유를 `reason`에 남기고 표에는 "판정 불가"로 적는다. `matrix`는 다른 셀을 계속 재고 종료 코드 0으로 끝난다.

- 처리량이 멈추기 전에 동시 요청 수 1,024나 진행 중인 본문의 상한(요청과 응답을 더해 연결당 32MiB, 전체 1GiB)에 닿았다. 본문이 크면 연결 수를 줄여 다시 잰다.
- 부하 생성기의 CPU 사용량이 그 부하 생성기가 쓸 수 있는 코어 수의 80% 이상이다. 한 머신에서 코어를 함께 쓰는 부하 생성기가 여럿이면 합쳐서도 계산한다. `taskset`으로 코어를 겹치지 않게 나눴으면 따로 계산한다. 부하 생성기를 다른 머신에 늘려 다시 잰다.

CPU 사용량이 80%보다 낮아도 부하 생성기가 한계일 수 있다. 부하 생성기를 하나 더 늘려 다시 재고, 처리량이 오르지 않는지 확인한다. 오르면 앞의 값은 서버의 한계가 아니다.

JVM이 덜 데워져도 한계가 낮게 나온다. 코어가 적을수록 심하다. `--warmup`을 두 배로 늘려 다시 재고, 한계가 5% 넘게 오르지 않는지 확인한다. `overload`의 과부하 구간이 실패 없이 한계의 110%를 모두 처리했다면 과부하가 아니었다. 판정이 "통과"여도 한계를 낮게 잰 것이므로 다시 잰다.

## 과부하와 회복(`overload`)

같은 연결을 유지한 채 한계의 50%(기준, `baseline`), 110%(과부하, `overload`), 50%(회복, `recovery`)를 이어서 돌린다. 구간마다 60초다.

| 옵션 | 기본값 | 설명 |
|---|---|---|
| `--overload-rate` | `110%` | 과부하 구간의 도착률. 100%를 넘어야 한다 |
| `--measure` | 60s | 구간 하나의 길이. 5초 이상, 초 단위다. 한계를 다시 재는 시간으로도 쓴다 |
| `--saturation` | (한계 탐색) | 이미 아는 한계(요청/초). 주면 탐색을 건너뛴다 |
| `--request-limit` | 탐색에서 고른 동시 요청 수의 2배 | 연결당 요청 한도. `overload`에서는 `--saturation`과 이 옵션을 항상 함께 준다 |
| `--sample-interval` | 1s | 서버 자원을 재는 간격 |

나머지는 `run`의 옵션을 쓴다(`--load-model`, `--rate`, `--inflight` 제외). 다음을 결과에 남긴다.

- `phases`: 구간별 성공 처리량(`throughputPerSecond`), 한계 대비 비율(`throughputRatioToLimit`), 실패 종류, 지연, 서버 자원. `server.peakRssBytes`는 그 구간의 최댓값이고 `server.rssBytes`는 끝날 때의 값이다. 최댓값은 `server.samples`번 잰 값 가운데 고른다.
- `windows`: 1초마다 성공 건수, 실패 종류별 건수, p99. 실패와 p99는 요청의 예정 시각으로, 성공 건수는 응답이 끝난 시각으로 나눈다.
- `recovery`: 부하를 내린 때부터 회복할 때까지의 시간(`seconds`). p99가 기준 구간 p99의 2배 이하이고 실패가 0인 1초 창이 5개 이어지면, 그 첫 창이 시작한 때를 회복한 때로 본다.

과부하 중의 처리량과 메모리에는 합격선이 없다. 값을 보고 사람이 판단한다.

실패는 네 가지로 나눠 센다(`failures`).

| 필드 | 뜻 |
|---|---|
| `localLimit` | 부하 생성기 쪽 자원 한도에 걸려 "처리 안 됨"으로 끝났다 |
| `notProcessed` | 그 밖의 "처리 안 됨" |
| `unknown` | "결과 모름" |
| `other` | 그 밖의 오류(성공이 아닌 응답 상태, 길이가 다른 본문 등) |

부하 생성기는 서버가 알린 한도를 지키므로 과부하의 실패는 대부분 `localLimit`이다. 이것은 서버가 거절했다는 증거가 아니다. `notProcessed`도 로컬에서 났는지 서버가 거절했는지 구분할 수 없다.

## 판정

`overload`와 `soak`은 결과에 `verdict`, `violations`, `inconclusiveReasons`를 남긴다. `--output`을 주면 판정을 표준 출력에도 쓴다.

| 판정 | `verdict` | 뜻 | 종료 코드 |
|---|---|---|---|
| 통과 | `PASS` | 불변 조건을 모두 지켰다 | 0 |
| 위반 | `VIOLATED` | 불변 조건을 하나 이상 어겼다 | 1 |
| 판정 불가 | `INCONCLUSIVE` | 부하 생성기 한계에 걸렸거나 한계를 찾지 못했다. 이때 나온 위반도 목록에 남긴다 | 1 |

| 불변 조건 | `invariant` | 명령 |
|---|---|---|
| 시험 중 끝난 연결이 없다 | `connectionsKept` | 둘 다 |
| 연결이 유지되는 동안 "결과 모름"이 없다 | `noUnknown` | 둘 다 |
| 결과 관찰 실패가 없다 | `noObservationFailure` | 둘 다 |
| 모든 요청이 결과를 정확히 하나 낸다 | `oneResultPerRequest` | 둘 다 |
| 기준 구간에 실패가 없다 | `baselineWithoutFailure` | `overload` |
| 회복 구간 안에 회복한다 | `recovery` | `overload` |
| 실패한 요청이 없다 | `noFailure` | `soak` |
| `LEAK:` 줄이 없다 | `noLeak` | `soak` |

## 부하 모델과 지연 측정

- **폐쇄형 포화**: 연결마다 미완료 요청 `inflight`(기본 8)개를 유지하고 하나가 끝나면 곧바로 다음을 보낸다. 처리량 상한을 잰다.
- **개방형 고정 도착률**: 요청의 **예정 시각**을 미리 정해 두고 그 시각에 보내며, 지연은 예정 시각부터 응답까지다. 서버가 느려도 지연이 축소되어 보이지 않는다(coordinated omission 방지). 지연은 HdrHistogram(마이크로초)으로 모아 p50/p99/p99.9를 낸다.
- 부하 생성기가 예정 시각을 지키지 못하면 `loadgenBottleneck`이 true가 된다. 그 실행의 수치는 서버 한계가 아니라 **클라이언트 한계**로 읽는다. 표에는 그 칸의 수치 뒤에 "(판정 불가)"를 붙인다. 워밍업이 짧아도 JVM이 데워지지 않아 이렇게 될 수 있다. 워밍업 중에 1초 넘게 밀리면 그때부터 일정을 다시 잡고 계속한다. 측정 구간에서 1초 넘게 밀리면 거기서 멈추고, 그때까지 잰 값을 남긴다.
- 워밍업 요청은 세지 않는다. 측정 구간의 요청 오류(`errors`)와 결과 모름(`unknown`) 수를 처리량과 함께 기록한다.

## TLS와 평문 대조군

기본은 TLS다. 운영 경로는 채널 보안이 필수이므로(ADR 0004) TLS를 켠 상태가 주 비교다. 양쪽 서버에 같은 조건을 강제한다.

- TLS 1.3만, 암호 스위트 `TLS_AES_128_GCM_SHA256`, JDK 기본 provider(자식 JVM의 `jdk.tls.*` 시스템 속성으로 고정)
- 실제 부하 전에 핸드셰이크를 한 번 해 협상된 프로토콜과 암호 스위트를 결과(`negotiatedTls`)에 기록한다. 전송 사이에 같음을 확인할 수 있다.

`--plaintext`는 **하네스 한정 대조군**이다. TLS 비용을 빼고 순수 전송 오버헤드를 분리해 보려는 용도로만 쓰며 결과에 `plaintextControl: true`로 표시된다. 이 옵션은 이 모듈의 CLI에만 있고 제품 API(`strand-nio`, `strand-netty`)나 기본값을 바꾸지 않는다. 제품 코드가 평문 연결을 허용하게 되는 것이 아니다.

## 자원 수집

모든 `run`의 측정 구간에서 서버와 부하 생성기 각각의 CPU(`cpuSeconds`, `cpuCores`), RSS, 스레드 수, 힙, GC(횟수·시간), 할당량을 처리량과 같은 JSON(`measurement.resources`)에 담는다. CPU·스레드·힙·GC·할당은 JMX, RSS는 `/proc/self/status`에서 읽으므로 **Linux가 필요**하다(없으면 분명한 메시지로 설정 오류가 난다). 할당량은 표본 시점에 살아 있는 스레드의 합이라 근사값이다. 정확한 할당과 핫스팟은 `--jfr` 기록을 `jfr` 도구나 JDK Mission Control로 본다. `--jfr`은 JFR이 없는 JVM에서, `--async-profiler`는 라이브러리 경로가 틀리면 설정 오류로 끝난다.

## 쓰기 정체(`stall`)

서버가 상대에게 큰 요청을 계속 밀어 넣게 한 뒤 상대 프로세스를 `SIGSTOP`으로 멈춰 읽지 않게 하고, 서버 RSS 증가(`memory.peakGrowthBytes`)와 연결이 끊기기까지의 시간(`detectionMillis`), 끊긴 원인(`close`)을 기록한다. 멈춤 신호를 로컬 프로세스에 보내므로 실행 명령(`--server-launcher`, `--loadgen-launcher`)과 함께 쓸 수 없다. 새 타이머 없이 기존 유휴 PING·확인 대기만으로 끊겨야 하며(ADR 0004), `--max-wait` 안에 끊기지 않으면 실패(종료 1)다. `--idle-ping`(기본 30s)·`--ack-timeout`(기본 5s)으로 감지 시간을 조절한다. 유휴 PING을 0으로 끈 설정에서는 읽기 멈춤만으로 끊기지 않는다(ADR 0004의 한계).

## soak

`soak`은 개방형 고정 도착률(`--rate`, 기본 1000/s)로 1시간(기본), `--long`이면 8시간 돌며 `--sample-interval`(기본 10s)마다 서버·부하 생성기의 RSS·스레드·힙·GC를 시계열(`series`)로 남기고, 시간당 RSS 증가량(`trend`)을 요약한다. 서버 표준 오류에서 netty 누수 감지기의 `LEAK:` 줄 수를 `leaks.count`로 센다. 실패한 요청이나 `LEAK:` 줄이 하나라도 있으면 "위반"이고 종료 코드는 1이다([판정](#판정)). 시간은 `--duration`으로 바꾼다. `--rate`는 요청/초 절대값만 받는다. `--plan`은 설정만 낸다.

누수 감지 수준은 `--leak-detection`으로 정하고 `leaks.detector`에 남긴다.

| 값 | 하는 일 | 쓰는 때 |
|---|---|---|
| `simple`(기본) | netty의 기본값이다. 버퍼의 일부(약 128개 중 1개)만 추적한다 | 오래 돌리며 부하를 판정할 때. 요청마다 되풀이되는 누수는 여기서도 드러난다 |
| `paranoid` | 모든 버퍼를 추적한다 | 낮은 부하로 짧게 돌려 드문 누수까지 찾을 때 |

`paranoid`로는 처리량과 지연을 판정하지 않는다. 서버가 느려지기 때문이다. 서버 1코어, 1KiB, 연결 100개에서 netty의 한계가 초당 29,446건에서 16,028건으로 줄었다(4코어 머신에서 한 번씩 잰 값, #616).

## 서버와 부하 생성기를 다른 머신에 두기

한 머신에서는 서버와 부하 생성기가 코어를 다투므로 서버의 한계를 알 수 없다. 같은 머신에서 잰 결과에는 `sharedHost: true`가 남고, 그 수치는 참고용이다.

### 준비

1. 모든 머신의 **같은 절대 경로**에 같은 JDK와 같은 도구 배포본을 둔다. 도구는 배포본을 복사하지 않는다. 시작할 때 프로세스마다 JDK 버전과 배포본의 해시를 알리고, 서로 다르면 실행을 끝낸다.
2. 도구를 돌릴 머신에서 다른 머신으로 비밀번호 입력 없이 `ssh`가 되게 한다.
3. 부하 생성기 머신에서 서버 머신으로 TCP 연결을 열 수 있게 한다. 서버 포트는 실행할 때마다 바뀌는 임시 포트다.
4. 부하 생성기 머신의 코어를 모두 더해 서버 코어의 2~3배로 잡는다. 부하 생성기는 요청 하나에 서버보다 CPU를 더 쓴다. 코어가 모자라면 한계를 찾기 전에 "판정 불가"로 끝난다.
5. 모든 머신에서 다른 작업을 멈춘다.

다음은 `/opt/strand-load`에 두는 예다. 모든 머신에서 이 디렉터리에 쓸 수 있어야 한다.

```
./gradlew :strand-support-load:installDist
for target in /opt/strand-load/ hostB:/opt/strand-load/ hostC:/opt/strand-load/; do
  rsync -a --delete strand-support-load/build/install/strand-support-load/ "$target"
done
```

### 실행

도구는 서버 머신에서 돌린다. 4단계 `stall`이 서버 머신에서 돌아야 하고, 개인 키도 이 머신을 벗어나지 않는다. 서버 주소가 `192.0.2.10`이면 다음과 같다.

```
STRAND_LOAD=/opt/strand-load/bin/strand-support-load
REMOTE=(--server-host 192.0.2.10 --loadgen-launcher "ssh hostB" --loadgen-launcher "ssh hostC")
$STRAND_LOAD run --connections 100 --body-bytes 1024 "${REMOTE[@]}" --output run.json
```

- 명령 하나가 모든 머신의 프로세스를 시작하고 정리한다. 부하 생성기가 모두 준비된 뒤 함께 시작한다. 도구가 중단되면 표준 입력이 닫히고, 원격 프로세스는 스스로 끝난다. 네트워크가 끊겨 `ssh`의 종료가 원격에 전해지지 않으면 프로세스가 남을 수 있다. 다시 재기 전에 원격 머신에서 `pgrep -f LoadCli`로 확인하고 남아 있으면 끝낸다.
- `--server-host`를 쓰면 그 주소에 닿는 누구나 시험 서버에 연결할 수 있다. 인증 값이 소스에 공개되어 있기 때문이다. 믿을 수 있는 망에서만 쓴다.
- 도구를 다른 머신에서 돌리려면 `--server-launcher "ssh hostA"`를 더한다.
- `--server-host`에는 IP 주소를 권한다. 이름을 쓰면 서버 머신에서 `127.0.1.1` 같은 루프백 주소로 풀릴 수 있다. `0.0.0.0`처럼 모든 인터페이스를 뜻하는 주소는 거부한다.
- 루프백이 아닌 주소에서는 TLS가 필수다. `--plaintext`나 평문 셀이 든 `matrix --extended`는 설정 오류다.
- `--loadgens`를 `--loadgen-launcher` 개수보다 크게 주면 실행 명령을 돌아가며 쓴다. 한 머신에 부하 생성기를 여럿 띄울 때 쓴다.
- 원격 셸이 인자를 다시 해석하므로, 실행 명령을 쓸 때 공백이나 셸 특수 문자가 든 인자는 설정 오류다.
- 임시 TLS 개인 키는 서버의 표준 입력으로만 넘긴다. 부하 생성기에는 인증서만 준다. 명령줄, 표준 출력, 결과 JSON에는 쓰지 않는다.

지연은 부하 생성기 하나의 시계로만 잰다. 부하 생성기가 여럿이면 지연 분포 원본을 합친 뒤 백분위를 계산한다. 부하 생성기별 값은 `runs[].loadgens`에, 머신별 JDK·OS·코어 수는 `runs[].machines`에 남는다.

## 고용량 시험 절차

위 [준비](#준비)를 마치고 `STRAND_LOAD`와 `REMOTE`를 정한 뒤 차례로 돌린다. netty 서버는 `--transport netty`(`matrix`는 `--transports netty`)로 같은 절차를 되풀이한다.

**1. 방향과 크기별 한계를 찾는다.**

```
$STRAND_LOAD matrix --find-limit --directions in,out,both --bodies-list 64,1024,4096,16384,65536 \
  --connections-list 100 --transports nio "${REMOTE[@]}" --output 1-limit.json
$STRAND_LOAD table --input 1-limit.json
```

셀 하나에 15~20분, 15셀에 4~5시간이 걸린다. `--loadgen-launcher`를 하나 더 주고 관심 있는 셀을 다시 재서 처리량이 오르지 않는지 확인한다.

**2. 한계의 50%와 80%를 300초 이상 유지하며 지연을 잰다.** 300초는 RFC 9411의 권장 최소값이다. 1단계 표의 처리량 중앙값을 `--saturation`에 넣는다.

```
$STRAND_LOAD run --load-model open --rate 50% --saturation <한계> --measure 300s \
  --connections 100 --request-bytes 64 --response-bytes 16384 "${REMOTE[@]}" --output 2-latency-50.json
$STRAND_LOAD run --load-model open --rate 80% --saturation <한계> --measure 300s \
  --connections 100 --request-bytes 64 --response-bytes 16384 "${REMOTE[@]}" --output 2-latency-80.json
```

`loadgenBottleneck`이나 `loadgenCpuSaturated`가 true인 실행은 버리고, 부하 생성기를 늘려 다시 잰다. 1단계 표의 "(판정 불가)" 칸도 마찬가지다.

**3. 과부하와 회복을 본다.**

```
$STRAND_LOAD overload --connections 100 --request-bytes 64 --response-bytes 16384 \
  "${REMOTE[@]}" --output 3-overload.json
```

**4. 읽지 않는 상대에게 큰 요청을 밀어 넣는다.** 서버 머신에서 실행 명령 없이 돌린다. 1MiB 요청 128개는 쓰기 대기열 상한 64MiB를 넘는다. `memory.peakGrowthBytes`로 서버 메모리가 어디서 멈추는지 본다.

```
$STRAND_LOAD stall --body-bytes 1048556 --inflight 128 --output 4-stall.json
```

**5. 한계의 80%로 오래 돌린다.** `soak`의 도착률은 비율을 받지 않는다. 한계가 40,000/s면 32,000을 넣는다. 1시간이 "통과"면 8시간을 돌린다. netty 서버는 마지막으로 낮은 부하에서 `paranoid`로 드문 누수를 찾는다.

```
$STRAND_LOAD soak --rate 32000 --connections 100 --request-bytes 64 --response-bytes 16384 \
  "${REMOTE[@]}" --output 5-soak-1h.json
$STRAND_LOAD soak --long --rate 32000 --connections 100 --request-bytes 64 --response-bytes 16384 \
  "${REMOTE[@]}" --output 5-soak-8h.json
$STRAND_LOAD soak --transport netty --leak-detection paranoid --duration 10m --rate 5000 --connections 100 \
  --request-bytes 64 --response-bytes 16384 "${REMOTE[@]}" --output 5-leak.json
```

`leaks`는 netty 서버에서만 뜻이 있다(`leaks.applicable`). 메모리와 스레드가 계속 느는지는 `trend`와 `series`로 본다.

## netty WebSocket 비교

`matrix --transports netty-tcp,netty-ws`는 같은 netty 서버·netty 클라이언트에서 TCP와 WebSocket 바인딩만 바꿔 같은 JSON 스키마로 비교한다(ADR 0007: WebSocket은 netty만 지원한다).

## 하네스 자체 시험용 옵션

다음 옵션은 하네스 자체 시험용이다. 측정 비교에는 쓰지 않는다.

| 옵션 | 하는 일 |
|---|---|
| `--server-delay` | 서버가 응답을 미룬다 |
| `--server-delay-after` | 서버가 첫 요청을 받고 이 시간이 지난 뒤부터 응답을 미룬다 |
| `--chaos-slow-loadgen` | 마지막 부하 생성기의 전송을 이만큼 늦춘다 |
| `--chaos-kill-server-after` | 서버를 강제 종료한다. 실행 명령과 함께 쓸 수 없다 |

## 결과

JSON이 원본이다(`schemaVersion`, `metadata`(JDK·OS·코어 수·git SHA·설정), `runs`, `summary`; 행렬은 `cells`, `overload`는 `phases`·`windows`·`recovery`). 표는 항상 JSON에서 만든다. `measurement`에서 읽는 법이 필요한 필드는 다음과 같다.

| 필드 | 뜻 |
|---|---|
| `throughputPerSecond` | 측정 구간의 초당 성공 응답 수 |
| `inBodyBytesPerSecond` / `outBodyBytesPerSecond` | 초당 본문 바이트. 프레임 헤더와 TLS 비용은 뺀 값이다 |
| `failures` | 실패의 종류별 건수([과부하와 회복](#과부하와-회복overload)) |
| `loadgenBottleneck` | 부하 생성기 하나라도 도착률 일정을 지키지 못했다(개방형) |
| `loadgenCpuSaturated` | 부하 생성기의 CPU 사용량이 그 부하 생성기가 쓸 수 있는 코어 수의 80% 이상이다 |
| `connectionsEnded` / `outstanding` / `repeatedResults` | 시험 중 끝난 연결 수, 마무리 대기 뒤 남은 요청 수, 결과를 두 번 이상 낸 요청 수 |
| `connectionEnds` | 끝난 연결을 이유별로 센 수. 키는 `종류:오류 코드:끊은 쪽`이고 `LOCAL`은 부하 생성기, `PEER`는 서버다. 예를 들어 `ERROR_CLOSE:6:LOCAL`은 부하 생성기가 서버의 무응답(`UNRESPONSIVE`)으로 끊은 것이다 |

결과는 커밋하지 않는다. 머신 종속 수치가 저장소를 오염하기 때문이다.

### 중간에 실패한 실행

실행이 중간에 실패해도 그때까지 끝난 측정은 버리지 않는다. 결과의 `status`가 `FAILED`이고 `failure`에 이유가 있다. 종료 코드는 1이고, `table`은 이 파일을 받지 않는다.

| 명령 | 남는 것 |
|---|---|
| `run` | 끝난 반복의 `runs` |
| `matrix` | 끝난 셀, 실패한 셀에서 끝난 탐색 단계(`limitSearch.steps`)와 시나리오, 반복 중간에 멈춘 시나리오의 끝난 반복(`interrupted`, 한계를 다시 재던 중이면 `limitSearch.confirmationRuns`) |
| `overload` | 끝난 한계 탐색(`limit.search`), 부하를 정한 한계(`limit`), 서버 자원 시계열(`series.server`), 부하 생성기가 낸 보고(`reported`) |
| `soak` | 서버 자원 시계열(`series.server`), 그때까지의 누수(`leaks`), 부하 생성기가 낸 보고(`reported`) |

`reported`는 보고한 부하 생성기만 합친 값이고, 그 수가 `reportedLoadgens`다. `--loadgens`보다 작으면 일부만 센 것이다.

끝난 측정이 하나도 없으면 파일을 만들지 않는다. 부하 생성기는 측정이 끝날 때 한 번 보고하므로, 그 전에 멈춘 측정의 요청 수와 지연은 남지 않는다. `stall`도 남기지 않는다.

## 재현 조건

수치는 다음에 따라 달라진다. 결과를 공유할 때 JSON의 `metadata`를 함께 남기고 아래를 기록한다.

- 코어 수와 서버·부하 생성기의 코어 분리 여부(같은 머신에서 코어를 다투면 서버 수치가 낮게 나온다. `taskset` 등으로 나눌 수 있다)
- JDK 버전, netty 릴리스(기본 4.1.141.Final), 커널·TLS 가속. netty 릴리스를 바꾸려면 `./gradlew :strand-support-load:installDist -PnettyVersion=<버전> --update-locks 'io.netty:*'`로 빌드한다. 이 명령은 `gradle.lockfile`을 고치므로 측정이 끝나면 `git restore '*gradle.lockfile'`로 되돌린다. `gradle/verification-metadata.xml`에 체크섬이 있는 4.1 버전만 쓸 수 있다. 4.2는 `NioEventLoopGroup` 폐기 예정 경고 때문에 컴파일이 실패한다
- netty 서버는 이벤트 루프 스레드 2개로 독립 실행한다(이미 netty가 있는 호스트에 삽입하는 경우는 범위 밖). 값은 JSON의 `nettyEventLoops`에 기록된다
- 서버와 부하 생성기의 앱 실행기는 각각 스레드 16개 고정 풀이다. 값은 JSON의 `executorThreads`에 기록된다. 크기를 정하지 않은 풀(`newCachedThreadPool`)은 쓰지 않는다. 연결마다 스레드가 있는 nio 서버를 코어 1개에서 재면 연결 스레드가 새 실행기 스레드를 만드는 곳에서 오래 멈춰, nio가 아니라 실행기를 재게 된다(#614)
- 지연은 시계 해상도와 스케줄링에 민감하다. `loadgenBottleneck`이 true인 실행은 버린다

## CI

CI는 컴파일과 명령줄로 돌리는 짧은 동작 시험만 돈다(방향, 실패 종류, 한계 탐색, 과부하와 판정, 실행 명령, 여러 부하 생성기, 표). 실제 두 머신 시험은 사람이 위 절차로 한다. 성능 수치는 단정하지 않는다. 러너의 수치는 잡음이 커서 근거로 쓸 수 없다.
