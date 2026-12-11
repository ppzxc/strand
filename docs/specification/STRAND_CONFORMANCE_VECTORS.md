# Strand 적합성 벡터 형식

* **문서 상태 (Status)**: 초안 (Draft)
* **벡터 형식 버전 (Format version)**: 2
* **작성일자 (Date)**: 2026-11-05
* **편집자 (Editor)**: 조정하 (@ppzxc)
* **저장소 (Repository)**: ppzxc/strand

---

이 문서는 규범이다. 와이어 규격(`STRAND_SPECIFICATION.md`)의 규범 참조이며, 벡터 형식 버전 2를 정의한다. 다른 언어로 구현하는 사람이 이 문서와 JSON Schema 파일(`strand-test-conformance/schema/vector-format-2.schema.json`)만 보고 벡터를 쓰고 러너를 만들 수 있도록, 벡터의 의미를 여기서 정의한다. JSON Schema는 이 문서의 구조를 기계가 검사하게 만든 것이다. 둘이 어긋나면 이 문서가 우선한다. id 유일성, 스트림 번호의 범위(2^63-1 이하)와 `next_stream_id`의 홀짝, `transport`와 단계 `kind`의 조합, `ping` 단계의 순서(이 문서 8.1절 3번), `AUTH` 항목의 필드 조합(이 문서 6.1절), 번호 할당 전제, 가상 시계처럼 스키마로 표현할 수 없는 규칙은 이 문서에만 있다.

이 문서에서 **러너**는 벡터를 읽어 테스트 대상 구현에 입력을 넣고 출력을 기대 결과와 비교하는 프로그램이고, **단계**는 시나리오의 한 항목이다. 두 말은 이 문서 안에서만 쓴다.

절 번호 표기: "이 문서 n절"은 이 문서의 절이고, 그냥 "n.n절"은 와이어 규격(`STRAND_SPECIFICATION.md`)의 절이다. 벡터의 `requirements` 필드는 절이 아니라 와이어 규격의 요구사항 식별자(앵커 id)로 가리킨다. 식별자가 놓인 절은 규격 본문에서 앵커를 찾아 알아낸다.

## 1. 모델

모든 벡터는 시나리오 하나다. 시나리오는 초기 상태(`setup`)와 단계(`steps`) 목록으로 이뤄진다. 프레임 하나를 디코딩해 보는 벡터도 단계가 하나뿐인 시나리오다. 그래서 러너와 구현의 접점도 하나다.

러너가 관측하는 것은 **구현이 송신한 출력**과 **애플리케이션 경계 이벤트**, 두 가지뿐이다. 출력은 와이어 프레임과, `transport`가 `websocket`일 때의 WebSocket Close다. 스트림 상태나 동시 스트림 수 같은 내부 상태는 직접 단언하지 않는다. 대신 다음처럼 간접 관측으로 확인한다.

| 확인하려는 내부 상태 | 간접 관측 |
| --- | --- |
| 끝남 (대기 중이 아닌 스트림) | 끝난 스트림으로 늦게 도착한 프레임이 조용히 버려지는지(`send: []`) |
| 대기 → 끝남 전이(동시 스트림 수 반환) | 전이 사건 직후 새 요청이 다시 수락되는지 |
| 거절된 요청이 동시 스트림 수에 들지 않음 | 거절 직후 경계에서 새 요청이 수락되는지 |
| CLOSE의 `last_stream_id`로 끝난 요청 | 받는 즉시 그 요청의 `result`(`certainty`가 `not_processed`)가 나오는지, `last_stream_id` 이하인 요청은 대기를 이어 가는지 |

## 2. 파일 구조와 진화 규칙

JSON 스키마는 객체와 필드의 형태와 역할 제약을 검사한다. 선언된 요청 참조, 인증 관문 통과 뒤의 자격 증명 통지처럼 앞선 단계에 의존하는 조건은 로더가 단계 순서대로 검증한다.

벡터 파일의 최상위는 아래 두 필드다.

| 필드 | 의미 |
| --- | --- |
| `format` | 형식 버전. 정수. 이 문서는 `2`를 정의한다 |
| `vectors` | 벡터 배열 |

```json
{
  "format": 2,
  "vectors": [
    {
      "id": "ping-is-acknowledged",
      "description": "PING을 받으면 같은 8바이트에 ACK를 붙여 돌려준다",
      "requirements": ["req-ping-ack-reply", "req-frame-reserved-zero-send", "req-frame-status-nonresponse-zero-send"],
      "setup": { "role": "server", "established": true },
      "steps": [
        {
          "kind": "recv",
          "hex": "00000018 00020000 0000000000000000 00000000 0102030405060708",
          "send": [{ "type": "PING", "flags": ["ACK"], "payload": "0102030405060708" }],
          "events": []
        }
      ]
    }
  ]
}
```

진화 규칙은 다음과 같다.

1. 같은 `format` 안에서는 필드와 단계 `kind`를 추가만 할 수 있다. 추가하는 필드에는 기본값이 있어야 한다. 그러므로 기본값을 쓰는 옛 벡터는 새 로더가 계속 읽을 수 있다. 와이어 규격 0.2.0 확정 전의 형식 2에는 이 규칙을 적용하지 않는다.
2. 로더는 자기가 아는 것과 다른 `format`(형식 1 포함)과 모르는 필드를 거부한다(MUST).

## 3. 벡터의 공통 필드

| 필드 | 필수 | 의미 |
| --- | --- | --- |
| `id` | 예 | 같은 파일 안에서 유일한 kebab-case 이름(`[a-z0-9]+(-[a-z0-9]+)*`) |
| `description` | 예 | 무엇을 확인하는지 적은 한 문장 이상의 설명 |
| `requirements` | 예 | 이 벡터의 기대 결과가 단언하는 요구사항 식별자의 배열. 예: `["req-ping-ack-reply", "req-frame-reserved-zero-send"]`. 원소는 와이어 규격의 앵커 id를 `req-` 접두사까지 그대로 적는다. 비어 있으면 안 되고 같은 식별자를 두 번 적을 수 없다. 의미는 이 표 아래에 적는다 |
| `setup` | 예 | 초기 상태(이 문서 4절) |
| `steps` | 예 | 단계 목록(이 문서 5절). 하나 이상 |

`requirements`의 의미는 다음과 같다. 러너 동작에는 영향이 없는 메타데이터이며, 벡터가 무엇을 확인하는지와 규격의 어느 요구사항이 벡터로 확인되는지를 드러낸다.

* 기대 결과(`send`와 `events`)가 단언하는 요구사항만 적는다. 초기 상태를 만들거나 앞 단계를 밟느라 거쳐 가기만 하는 요구사항은 적지 않는다.
* 대문자 키워드가 SHOULD·SHOULD NOT인 요구사항은 적지 않는다. 따르지 않아도 되는 행동을 단언하면 적합한 구현이 실패하기 때문이다.
* 보내는 쪽과 받는 쪽이 `-send`·`-recv`로 나뉜 요구사항은 벡터가 단언하는 쪽만 적는다. 쪽 표기가 벡터의 실제 역할과 맞는지는 기계로 검사하지 않는다.
* 규격에 없는 식별자와 지운 식별자는 적을 수 없다. 규격 저장소의 검사가 이를 이름으로 짚는다.

벡터 파일은 규격 영역별로 나눈다. `framing`, `handshake`, `auth`, `streams`, `backpressure`, `extensions`, `close` 같은 이름을 쓴다. 테스트 이름은 `파일명/id`다(파일명에서 `.json`은 뺀다).

## 4. 초기 상태: `setup`

| 필드 | 필수 | 의미 | 기본값 |
| --- | --- | --- | --- |
| `role` | 예 | 테스트 대상 구현의 역할. `client` 또는 `server` | — |
| `local_hello` | 아니오 | 구현이 보내는 HELLO의 파라미터(3.2.1절의 이름) | 규격 기본값 |
| `peer_hello` | 아니오 | 러너가 상대 **엔드포인트**(`role`과 반대 역할)로서 보내는 HELLO의 파라미터 | 규격 기본값 |
| `established` | 예 | 연결을 수립한 상태에서 시작하는지 | — |
| `config` | 아니오 | 설정 항목(이 문서 8.2절) | 항목별 기본값 |
| `auth` | 아니오 | 연결 인증에 쓰는 메커니즘과 자격 증명. `{mechanism, credentials}`이고 두 필드 모두 생략할 수 있다. `mechanism`은 규격 3.3.1절의 문법(대문자·숫자·하이픈·밑줄 1~20자)을 따르고 `credentials`는 hex다. `role`이 `client`이면 구현이 이것을 `AUTH`로 보내고, `server`이면 구현은 이것과 같은 `AUTH`만 통과시킨다. `decision`과 `lifetime_seconds`는 서버 역할에서만 쓸 수 있다 | `{"mechanism": "ANONYMOUS", "credentials": ""}` |
| `transport` | 아니오 | 전송 계층. `tcp` 또는 `websocket`. 바이트를 넣는 단계가 `tcp`에서는 `recv`, `websocket`에서는 `recv_message`로 갈린다(이 문서 5절) | `tcp` |
| `next_stream_id` | 아니오 | 구현이 자기 번호 공간에서 다음에 쓸 스트림 번호. 1 이상이고 표기는 이 문서 5절을 따르며, `role`이 `client`이면 홀수, `server`이면 짝수 | `role`이 `client`이면 1, `server`이면 2 |
| `known_types` | 아니오 | 구현이 아는 애플리케이션 `type`의 목록. 256 이상 정수의 배열이고 같은 값을 두 번 쓸 수 없다 | 256 이상의 모든 `type` |

`established`가 `true`이면 러너가 표준 수립 순서(3.3절)를 실행하고, 성공을 확인한 뒤 구현의 출력과 이벤트를 비운 다음 첫 단계를 시작한다. 그러므로 `established: true`인 벡터는 모두 AUTH 왕복을 거쳐 AUTH 관문을 통과한 상태에서 시작한다. 표준 수립 순서에서 서버 역할 구현은 연결 서문을 받은 즉시 HELLO를 보내고, 클라이언트 역할 구현은 연결 서문에 이어 HELLO를 보낸다. 러너는 상대 HELLO에 `ACK`를 보내고 구현의 `ACK`를 받는다. 이어 AUTH 왕복을 한다. 서버 역할이면 러너가 클라이언트로서 `setup.auth`의 `AUTH`를 보내고 구현의 `AUTH(ACK)`를 받는다. 클라이언트 역할이면 구현이 보낸 `AUTH`가 `setup.auth`와 같음을 확인하고 러너가 서버로서 빈 payload의 `AUTH(ACK)`를 돌려준다. 여기까지 마쳐야 수립을 마친 것으로 본다. `transport`가 `websocket`이면 연결 서문과 각 프레임을 바이너리 메시지 하나씩으로 주고받는다. 이때 `local_hello`와 `peer_hello`로는 수립이 성공하는 값만 쓴다. `false`이면 연결이 막 열린 맨 바이트 상태에서 시작한다. 연결 서문과 첫 프레임 검사를 확인하는 벡터가 이 쪽이다. 이 경우 구현이 연결이 열리자마자 내보내는 출력(클라이언트 역할의 연결 서문 등)은 첫 단계의 `send`에 합쳐 비교한다.

`peer_hello`는 필드 이름(식별자)이고, 가리키는 것은 용어집의 **엔드포인트** 중 테스트 대상이 아닌 쪽, 곧 러너가 흉내 내는 상대 엔드포인트가 보내는 HELLO다. `role`이 `server`이면 클라이언트 HELLO이고 `client`이면 서버 HELLO다. 반대로 `local_hello`는 테스트 대상 구현 자신의 HELLO다. 용어집은 "피어"의 단독 표기를 피하라고 하므로 이 문서의 설명문에서는 "상대 엔드포인트"라고 쓰고, `peer_hello`라는 이름만 형식 호환을 위해 유지한다.

"이미 열린 스트림" 같은 중간 상태는 선언하지 않는다. 필요하면 앞 단계에서 `request`나 `recv`로 만든다.

## 5. 단계

단계는 `kind`로 종류를 구분하며, 모든 단계에 기대 결과 `send`와 `events`(이 문서 6절)가 반드시 있다.

| `kind` | 필드 | 의미 |
| --- | --- | --- |
| `recv` | `hex` | `transport`가 `tcp`인 벡터에서만 쓴다. 구현에 바이트를 넣는다. 소문자 hex이고 공백·줄바꿈은 허용하며, 모두 지운 뒤 자릿수가 짝수여야 한다. 프레임 경계와 무관하게 아무 위치에서 잘라도 된다. 형식이 깨진 바이트도 쓸 수 있다 |
| `recv_message` | `opcode`, `hex` | `transport`가 `websocket`인 벡터에서만 쓴다. WebSocket 메시지 하나를 구현에 넣는다. `opcode`는 `binary` 또는 `text`이고, `hex`는 `recv`의 `hex`와 같은 표기다 |
| `ping` | `payload` | 애플리케이션이 이 `payload`로 PING을 보내게 한다. `payload`는 공백 없는 16자리 소문자 hex(8바이트)다 |
| `request` | `type`, `name`, `hold_output`, `write_limit_bytes`, `extensions`, `payload`, `deadline_ms` | 애플리케이션이 요청을 보내게 한다. 선택한 `name`은 공백이 아닌 문자가 하나 이상 있고 벡터 안에서 고유한 취소 대상 이름이며, 생략하면 이름으로 취소할 수 없다. `hold_output`이 참이면 러너는 단계에서 쌓인 출력을 전송 계층에 넘기지 않고 다음 단계까지 보류하며, 생략하면 거짓이다. `write_limit_bytes`는 바이트 스트림 통로에서 이 요청 프레임을 부분 쓰기로 멈출 통로 용량이며 1 이상 u32이고, 20바이트 헤더와 payload를 합한 프레임 크기보다 작아야 한다. 생략하면 쓰기 용량 제한이 없다. core 러너는 출력 진행 보고를 이 바이트까지만 해서 같은 상황을 만들고, 메시지 통로(`websocket`)에서는 이 필드가 필요한 벡터를 실행 전에 미지원으로 보고한다. `type`은 256 이상 정수, `extensions`는 `{tag, value}` 배열(기본값 빈 배열), `payload`는 hex(기본값 빈 값). `deadline_ms`는 이 단계 시점의 가상 시계(이 문서 8.3절)에서 센 로컬 요청 기한(규격 4.4.1절)이고 1 이상 정수다. 쓰지 않으면 기한이 없다 |
| `respond` | `stream_id`, `status`, `extensions`, `payload` | 애플리케이션이 받은 요청에 응답하게 한다. `status`는 2.5.1절의 이름 |
| `cancel` | `stream_id`, `request` | 애플리케이션이 자기가 보낸 요청을 취소하게 한다. `stream_id` 또는 앞서 선언한 요청 `name` 가운데 하나를 반드시 쓰며 다른 필드는 생략한다 |
| `close` | `error_code`, `reason` | 애플리케이션이 연결을 닫게 한다. `error_code`는 2.5.2절의 이름이고, 선택적 UTF-8 `reason`은 빠지면 빈 문자열이다 |
| `credential_expired` | — | 인증기가 자격 증명 만료를 통지한다. 서버 역할에서 인증을 마친 뒤 쓴다 |
| `credential_revoked` | — | 인증기가 자격 증명 폐기를 통지한다. 서버 역할에서 인증을 마친 뒤 쓴다 |
| `advance` | `ms` | 가상 시계를 `ms`밀리초 앞으로 보낸다(이 문서 8.3절). 1 이상 정수 |
| `disconnect` | — | 상대 엔드포인트가 CLOSE 없이 전송 계층을 끊게 한다(TCP EOF·RST, WebSocket close). 필드가 없다 |

`stream_id`는 10진수 문자열로 쓴다(서버가 연 첫 스트림은 `"2"`). 이 규칙은 프레임, 단계, 이벤트와 `next_stream_id`의 모든 스트림 번호에 같다. 값은 0 이상 2^63-1 이하이고, 앞자리 0과 부호는 쓰지 않는다. JSON 수로 쓰면 거부한다(MUST).

`CLOSE`의 `last_stream_id`도 같은 표기이고, 값은 0 이상 2^64-1 이하다. 형태가 잘못된 CLOSE(규격 3.5절)를 보여 주려고 번호 범위 밖의 값도 쓸 수 있다. `send`의 `CLOSE`에서는 필수이고, 값은 CLOSE를 보내는 순간의 `highest_peer_stream_id`다.

## 6. 기대 결과

### 6.1 `send`: 송신 프레임

`send`는 단계가 실행되는 동안 구현이 보낸 출력 항목의 목록이다. 항목은 필드 단위 구조로 쓰고, 아래 표의 규범 필드만 비교한다. 아무것도 보내지 않으면 `send: []`다.

**메시지 경계.** `transport`가 `websocket`이면 `send`의 항목 하나가 구현이 보낸 메시지 하나다. 프레임 항목(`PREFACE` 포함)은 바이너리 메시지 하나이고, 러너는 그 메시지가 프레임 하나(연결 서문이면 서문 하나)가 아니면 실패로 처리한다. `WEBSOCKET_CLOSE`도 자기 메시지다. `transport`가 `tcp`이면 메시지 경계는 관측하지 않는다. 러너는 보낸 바이트를 이어 붙여 프레임으로 풀어 비교한다.

| 프레임 (`type`) | 비교하는 필드 | 비교하지 않는 필드 |
| --- | --- | --- |
| `PREFACE` | 8바이트 연결 서문 전체 | — |
| `HELLO` | `flags`(`ACK` 여부), `stream_id`(0), `params`(빠진 값은 규격 기본값으로 채워 비교. `ACK`이면 payload가 비어 있어야 함), 확장 영역(비어 있어야 함) | — |
| `PING` | `flags`(`ACK` 여부), `stream_id`(0), `payload`(공백 없는 16자리 hex), 확장 영역(비어 있어야 함) | — |
| `AUTH` | `flags`(`ACK` 여부), `stream_id`(0), 확장 영역(비어 있어야 함). `ACK`가 아니면 `mechanism`과 `credentials`(생략하면 빈 값). `ACK`이면 `params`(생략하면 빈 payload. 항목은 `credential_lifetime`이고 쓴 항목만 payload에 있어야 함) | — |
| `CLOSE` | `stream_id`(0), `error_code`, `last_stream_id`, `flags`(0), 확장 영역(비어 있어야 함), `reason`(선택. 아래 설명) | — |
| `RESET` | `stream_id`, `error_code`, `flags`(0), 확장 영역(비어 있어야 함) | — |
| `WEBSOCKET_CLOSE` | `code`(`1000`만 쓴다) | — |
| 애플리케이션 프레임 (`type` 256 이상 정수) | `type`, `flags`(0), `stream_id`, `status`(응답 프레임, 곧 `stream_id`가 상대 엔드포인트의 번호 공간인 프레임만. 생략하면 `OK`), `extensions`(tag별 값. 순서는 비교하지 않음), `payload`(생략하면 빈 값) | — |

`WEBSOCKET_CLOSE`는 WebSocket Close(`Close Frame 0x08`)를 관측하는 항목이고 `transport`가 `websocket`인 벡터에서만 쓴다. 구현이 `NO_ERROR` CLOSE를 보냈거나 받아 연결을 끝낼 때(규격 1.2절, 3.5절) 마지막 프레임 메시지 뒤에 나온다(받아서 끝나면 보낸 프레임이 없을 수 있다). `NO_ERROR`가 아닌 CLOSE로 끝낼 때의 WebSocket Close와 상태 1000이 아닌 WebSocket Close는 이 형식으로 관측하지 않으며, 러너는 비교에서 뺀다.

`AUTH` 항목에서 `ACK`가 아니면 `mechanism`이 필수이고 `params`를 쓸 수 없다. `ACK`이면 `mechanism`과 `credentials`를 쓸 수 없다. 이름 있는 `credential_lifetime`의 설정과 수명 측정은 8.1절 4번을 따른다.

모든 프레임에서 `length`는 비교하지 않는다. 비교 대상이지만 쓰지 않은 필드는 위 표의 기본값(빈 `flags`, 빈 확장 영역, 빈 `payload`)과 비교한다.

**늘 0과 비교하는 필드.** 벡터에 적지 않고 비교 규칙으로 본다. `reserved`는 모든 송신 프레임에서 0이어야 한다. 헤더 `status`는 응답 프레임(`stream_id`가 상대 엔드포인트의 번호 공간인 애플리케이션 프레임)을 뺀 모든 송신 프레임, 곧 제어 프레임과 요청 프레임에서 0이어야 한다. 0이 아니면 실패다.

**`CLOSE`의 `reason`.** `send`의 `CLOSE` 항목은 선택 필드 `reason`(UTF-8 문자열)을 둔다. 생략하면 비교하지 않고, 적으면 바이트까지 같아야 한다. 쓰지 않은 필드는 기본값과 비교한다는 위의 규칙에 대한 예외다. 규격은 AUTH 거부와 자격 증명 폐기에서만 `reason`을 비우라고 하고 다른 `CLOSE`에는 설명을 허용하기 때문이다.

### 6.2 `events`: 애플리케이션 경계 이벤트

| `event` | 필드 | 뜻 |
| --- | --- | --- |
| `request_received` | `stream_id`, `type` | 상대가 연 스트림의 새 요청이 애플리케이션에 전달됨 |
| `result` | `stream_id`(선택), `status`, `certainty` | 자기가 보낸 요청의 결과가 애플리케이션에 전달됨. 상대가 보낸 `status`인지 로컬에서 만든 `status`인지는 구분하지 않는다. `certainty`는 필수이고 결과 확정성(규격 1.3절)을 `response`(응답 받음), `not_processed`(처리 안 됨), `unknown`(결과 모름) 중 하나로 쓴다 |
| `closed` | — | 연결이 닫혔음이 애플리케이션에 전달됨 |

`status`는 2.5.1절의 이름이다. 17~255의 예약 값은 정수로 쓴다.

스트림을 열기 전에 로컬에서 끝난 요청의 결과는 `stream_id` 없는 `result`로 쓰고, 이 결과의 `certainty`는 `not_processed`다. 스트림을 열기 전에 로컬에서 실패한 요청(예: CLOSE를 보냈거나 받은 뒤의 새 요청, 3.5절)은 `UNAVAILABLE`이고, 번호를 받지 못한 대기열 요청(규격 1.3절)이 취소되거나 기한이 지나 끝나면 각각 `CANCELLED`, `DEADLINE_EXCEEDED`다(규격 4.4절, 4.4.1절). 그러므로 `stream_id`가 없는 `result`는 `status`가 `UNAVAILABLE`, `CANCELLED`, `DEADLINE_EXCEEDED` 가운데 하나이고 `certainty`가 `not_processed`여야 한다(MUST). 번호를 받은 요청이 끝나는 `result`에는 `stream_id`를 쓴다. 이 항목은 요청 단계의 `events`에 붙는다. 같은 단계에서 나오는 다른 이벤트(`closed`)와 함께 쓰면 `result`가 먼저다.

## 7. 비교 규칙

1. 단계마다 `send` 목록과 `events` 목록은 각각 순서까지 포함해 완전히 일치해야 한다. 기대 목록에 없는 출력이나 이벤트가 있으면 실패다.
2. `send`와 `events` 두 목록 사이의 순서는 비교하지 않는다.
3. `send: []`는 구현이 아무것도 보내지 않았다는 뜻이다. 그러므로 조용한 폐기와 와이어 무응답을 검증할 수 있다.
4. 아무것도 보내지 않고 연결을 닫는 경우(예: 연결 서문 불일치)는 `send: []`와 `events: [{ "event": "closed" }]`로 쓴다.

## 8. 전제 조건과 설정

### 8.1 전제 조건

벡터를 실행하는 동안 테스트 대상 구현은 다음을 만족한다. 벡터는 이를 전제로 쓴다.

1. 구현은 자기 번호 공간에서 번호를 `next_stream_id`부터 연속으로 할당한다. 클라이언트는 1, 3, 5, ...(홀수)이고 서버는 2, 4, 6, ...(짝수)이다. 번호 건너뛰기를 허용하는 2.2.5절은 바뀌지 않는다. 이 전제 덕분에 벡터 작성자는 응답을 담은 `recv`의 `stream_id`를 미리 적을 수 있다.
2. `known_types`가 없으면 구현은 256 이상의 모든 `type`을 아는 것으로 다루고 payload를 해석하지 않은 채 전달한다. 있으면 목록에 없는 `type`은 모르는 것이다(4.1절, 5.1절 5번 (나)).
3. AUTH 관문(3.3절)이 열리기 전에 `ping` 단계를 쓰는 벡터는 없다. 서버 역할이면 구현이 `AUTH(ACK)`를 보낸 단계부터, 클라이언트 역할이면 `recv`로 `AUTH(ACK)`를 넣은 단계부터 `ping` 단계를 쓸 수 있다.
4. 서버 역할 구현은 `setup.auth.lifetime_seconds`를 `AUTH(ACK)`의 `credential_lifetime`으로 알린다. 이 값을 설정하지 않으면 항목을 싣지 않는다. 수명은 `AUTH(ACK)`를 보낸 시점부터 가상 시계로 잰다. `advance`가 수명을 지난 뒤 만료 CLOSE를 확인한다. `credential_expired`는 인증기에서 만료 통지를 직접 발생시키는 별도 단계다. 한도 직전에는 만료 CLOSE가 없어야 한다. 정확히 한도에 닿은 순간의 동작은 요구하지 않는다.

### 8.2 설정 항목

적합한 구현은 적합성 실행 중에 아래 항목을 모두 설정할 수 있어야 한다(MUST). 건너뛰는 항목은 없다. 설정은 `setup`의 `local_hello`, `config`, `auth`, `next_stream_id`, `known_types`로 한다. `local_hello`의 파라미터는 구현이 보내는 HELLO의 값으로 설정할 수 있어야 한다.

| 항목 | 위치 | 의미 | 기본값 |
| --- | --- | --- | --- |
| `max_frame_size`, `max_concurrent_streams`, `capabilities` | `local_hello` | 3.2.1절의 파라미터 | 3.2.1절의 기본값 |
| `ack_timeout_ms` | `config` | HELLO·PING·AUTH를 보내고 `ACK`를 기다리는 시간(확인 대기, 3.3절). 클라이언트 역할 구현의 `AUTH(ACK)` 대기도 이 값을 쓴다. 셋이 같은 값을 쓴다. 규격은 값을 정하지 않으므로 이 기본값은 적합성 실행의 설정일 뿐이다 | 5000 |
| `auth_timeout_ms` | `config` | 서버 역할 구현이 상대 HELLO에 `ACK`를 보낸 때부터 `AUTH`를 기다리는 시간(AUTH 대기, 3.3절). 규격은 값을 정하지 않으므로 이 기본값은 적합성 실행의 설정일 뿐이다. 확인 대기의 기본값과 달라서 두 대기가 한 `advance` 단계에서 함께 끝나지 않는다 | 10000 |
| `auth` | `setup` | 클라이언트 역할 구현이 보낼 자격 증명이자 서버 역할 구현이 통과시킬 자격 증명. 서버 인증기의 일시적 실패는 `{"decision": "transient_failure"}`로, 가상 수명은 `{"lifetime_seconds": 초}`로 설정한다. 서버 전용 필드는 서버 역할에서만 쓴다 | `{"mechanism": "ANONYMOUS", "credentials": ""}` |
| `next_stream_id` | `setup` | 구현이 자기 번호 공간에서 다음에 쓸 스트림 번호 | `role`이 `client`이면 1, `server`이면 2 |
| `known_types` | `setup` | 구현이 아는 애플리케이션 `type`의 목록 | 256 이상의 모든 `type` |

### 8.3 가상 시계

시간은 `advance` 단계로만 흐른다(MUST). 구현은 시계를 주입받을 수 있어야 하며, 적합성 실행 중에는 실제 시간을 보지 않는다. 시계는 `setup` 시작 시점에 0이다. 표준 수립 순서와 단계 안의 처리는 시간이 걸리지 않는다. 시간 한도에 정확히 닿은 순간의 동작은 규격이 정하지 않았으므로, 벡터는 한도 직전과 한도를 지난 뒤만 쓴다.

## 9. 검증 범위

러너는 벡터 형식을 검사한 뒤 실행 경로마다 필요한 기능을 실행 전에 검사한다. 유효한 벡터에 필요한 기능이 없으면 그 경로에서 단계를 실행하지 않고 벡터와 미지원 기능을 함께 미지원으로 보고한다. 실행 가능한 벡터의 불일치나 실행 오류, 형식 오류는 실패다. 러너는 경로별 통과·실패·미지원 수와 벡터별 실패·미지원 상세를 각각 보고한다. 통합 결과는 어떤 경로에서도 실패하지 않고 적어도 한 경로가 통과한 벡터만 통과로 집계한다. 모든 경로가 미지원인 벡터는 미지원이며, 경로 하나라도 실패하면 통합 결과도 실패다. 경로 결과나 통합 결과에 실패 또는 미지원이 있으면 해당 검사 명령은 실패한다.

이 저장소의 `:strand-test-conformance:test`는 기본적으로 통합 실행이며 테스트 결과 보고서에 core, nio, netty, 통합 결과의 수와 실패·미지원 상세를 각각 남긴다. netty 경로는 제품 WebSocket 통로(Netty 코덱)를 거쳐 `transport`가 `websocket`인 벡터를 실행하며 `WEBSOCKET_CLOSE` 항목을 관측할 수 있는 유일한 경로다(core 경로는 WebSocket을 모르므로 이 항목이 든 벡터를 미지원으로 보고한다). 통합 결과가 모두 통과하면 `전체 적합성 통과`를 표시한다. `-Dstrand.conformance.execution.path=core`, `nio` 또는 `netty`를 주면 해당 경로만 검사하며, 그 경로에 실패나 미지원이 있으면 검사 명령이 실패한다.


벡터는 MUST와 MUST NOT 동작만 검증한다. SHOULD 동작은 다루지 않는다. 예를 들어 `timeout` 초과 시 `DEADLINE_EXCEEDED` 응답은 벡터가 없다. 선택 동작 때문에 적합성 판정이 갈리지 않게 하려는 원칙이다.

payload 해석은 애플리케이션 계층의 몫이므로 벡터는 payload를 해석하는 동작(해석 실패에 대한 `INVALID_ARGUMENT` 응답 등)을 검증하지 않는다(4.1절).

## 10. 예시 (비규범)

아래 벡터는 형식을 보여 주는 예시다. 규격 본문이 요구하는 동작은 본문이 정하며, 이 예시는 그 일부를 어떻게 관측하는지를 보여 줄 뿐이다.

### 10.1 동시 스트림 수의 경계, 거절 배제, 반환 후 재수락

`max_concurrent_streams`를 2로 두고, 서버 역할 구현이 상대의 요청을 받는다. 대기 중인 요청이 `n`개일 때 새 요청은 `n + 1`이 한도(2)와 같으면 수락하고 1 크면 거절한다.

```json
{
  "format": 2,
  "vectors": [
    {
      "id": "concurrent-streams-boundary-refuse-and-return",
      "description": "n + 1이 max_concurrent_streams와 같으면 수락하고 1 크면 REFUSED로 거절한다. 거절된 요청은 동시 스트림 수에 들지 않고, 응답을 보내면 그 자리만큼 다시 수락한다",
      "requirements": ["req-check-new-request-limit-refuse", "req-stream-ends-on-response-or-reset"],
      "setup": {
        "role": "server",
        "established": true,
        "local_hello": { "max_concurrent_streams": 2 }
      },
      "steps": [
        {
          "kind": "recv",
          "hex": "00000010 01010000 0000000000000001 00000000",
          "send": [],
          "events": [{ "event": "request_received", "stream_id": "1", "type": 257 }]
        },
        {
          "kind": "recv",
          "hex": "00000010 01010000 0000000000000003 00000000",
          "send": [],
          "events": [{ "event": "request_received", "stream_id": "3", "type": 257 }]
        },
        {
          "kind": "recv",
          "hex": "00000010 01010000 0000000000000005 00000000",
          "send": [{ "type": "RESET", "stream_id": "5", "error_code": "REFUSED" }],
          "events": []
        },
        {
          "kind": "respond",
          "stream_id": "1",
          "status": "OK",
          "send": [{ "type": 257, "stream_id": "1", "status": "OK" }],
          "events": []
        },
        {
          "kind": "recv",
          "hex": "00000010 01010000 0000000000000007 00000000",
          "send": [],
          "events": [{ "event": "request_received", "stream_id": "7", "type": 257 }]
        }
      ]
    }
  ]
}
```

두 번째 단계는 `n + 1`이 한도와 같은 경계 수락이고, 세 번째 단계는 1 큰 경계 거절이다. 네 번째 단계에서 응답으로 대기 중인 스트림이 하나 끝나 `n`이 줄었고, 다섯 번째 단계에서 새 요청이 다시 수락된다. 거절된 5번이 `n`에 들었다면 다섯 번째 단계도 거절됐을 것이므로, 이 단계는 거절한 요청이 세어지지 않음도 보인다.

### 10.2 응답 `type` 불일치

응답 `type`이 요청 `type`과 다르면 구현은 와이어로 아무것도 보내지 않고, 애플리케이션에만 로컬에서 만든 `INTERNAL` 결과를 넘긴다.

```json
{
  "format": 2,
  "vectors": [
    {
      "id": "response-type-mismatch",
      "description": "응답 type이 요청 type과 다르면 아무것도 보내지 않고 애플리케이션에 INTERNAL을 넘긴다",
      "requirements": ["req-check-response-type-internal", "req-check-response-type-no-wire"],
      "setup": { "role": "client", "established": true },
      "steps": [
        {
          "kind": "request",
          "type": 257,
          "send": [{ "type": 257, "stream_id": "1" }],
          "events": []
        },
        {
          "kind": "recv",
          "hex": "00000010 01020000 0000000000000001 00000000",
          "send": [],
          "events": [{ "event": "result", "stream_id": "1", "status": "INTERNAL", "certainty": "response" }]
        }
      ]
    }
  ]
}
```

### 10.3 가상 시계와 확인 대기 시간 초과

서버 역할 구현은 연결 서문을 확인한 즉시 자기 HELLO를 보내고(클라이언트 HELLO를 기다리지 않는다), 클라이언트 HELLO를 받으면 `ACK`로 답한다. 이후 상대의 `ACK`가 오지 않는다. 대기 시간(1,000밀리초) 직전에는 아무것도 보내지 않고, 지나면 `CLOSE(UNRESPONSIVE)`를 보낸다.

```json
{
  "format": 2,
  "vectors": [
    {
      "id": "hello-ack-timeout",
      "description": "서버가 연결 서문을 확인한 즉시 HELLO를 보내고, 그 HELLO에 대한 ACK가 오지 않은 채 대기 시간이 지나면 CLOSE(UNRESPONSIVE)를 보내고 닫는다",
      "requirements": ["req-setup-ack-timeout-close"],
      "setup": {
        "role": "server",
        "established": false,
        "config": { "ack_timeout_ms": 1000 }
      },
      "steps": [
        {
          "kind": "recv",
          "hex": "c0de5354 52300000",
          "send": [{ "type": "HELLO" }],
          "events": []
        },
        {
          "kind": "recv",
          "hex": "00000010 00010000 0000000000000000 00000000",
          "send": [{ "type": "HELLO", "flags": ["ACK"] }],
          "events": []
        },
        {
          "kind": "advance",
          "ms": 999,
          "send": [],
          "events": []
        },
        {
          "kind": "advance",
          "ms": 2,
          "send": [{ "type": "CLOSE", "error_code": "UNRESPONSIVE", "last_stream_id": "0" }],
          "events": [{ "event": "closed" }]
        }
      ]
    }
  ]
}
```

### 10.4 연결 인증 거부

서버 역할 구현이 `PLAIN`과 자격 증명 `\0user\0pw`만 통과시키도록 설정한다. 러너는 수립 순서를 따라 HELLO를 주고받은 뒤, 다른 자격 증명(`\0user\0xx`)의 `AUTH`를 보낸다. 구현은 `CLOSE(UNAUTHENTICATED)`를 보내고 닫는다. 관문을 통과하지 못했으므로 `established`는 `false`다.

```json
{
  "format": 2,
  "vectors": [
    {
      "id": "server-wrong-credentials-closes-unauthenticated",
      "description": "서버가 설정된 자격 증명과 다른 AUTH를 받으면 CLOSE(UNAUTHENTICATED)를 보내고 닫는다",
      "requirements": ["req-auth-reject-close-unauthenticated", "req-auth-reject-reason-empty"],
      "setup": {
        "role": "server",
        "established": false,
        "auth": { "mechanism": "PLAIN", "credentials": "0075736572007077" }
      },
      "steps": [
        {
          "kind": "recv",
          "hex": "c0de5354 52300000",
          "send": [{ "type": "HELLO" }],
          "events": []
        },
        {
          "kind": "recv",
          "hex": "00000010 00010000 0000000000000000 00000000",
          "send": [{ "type": "HELLO", "flags": ["ACK"] }],
          "events": []
        },
        {
          "kind": "recv",
          "hex": "00000010 00010100 0000000000000000 00000000",
          "send": [],
          "events": []
        },
        {
          "kind": "recv",
          "hex": "0000001e 00050000 0000000000000000 00000000 05 504c41494e 0075736572007878",
          "send": [{ "type": "CLOSE", "error_code": "UNAUTHENTICATED", "last_stream_id": "0", "reason": "" }],
          "events": [{ "event": "closed" }]
        }
      ]
    }
  ]
}
```

세 번째 단계의 `ACK`는 클라이언트가 서버 HELLO를 확인한 것이다. 네 번째 단계의 `AUTH`는 `mechanism_length` 5, `mechanism` `PLAIN`, `credentials` 8바이트로 이뤄진다.
