# ADR-0011: 앱 설정 값은 Secrets Manager 대신 SSM Parameter Store에 보관

- 상태: 채택됨
- 결정일: 2026-12-08

## 맥락

운영 서버는 배포 때 `fetch-env.sh`로 시크릿 값 11개를 읽어 `.env`를 만든다. 지금까지는 Secrets Manager에
값마다 시크릿 하나씩 두었다. 단일 EC2로 옮긴 뒤 월 비용이 약 $24 수준이 되자, 시크릿 요금
(개당 월 $0.40, 합계 $4.40)이 전체의 약 18%를 차지했다. 자동 교체(rotation)는 쓰지 않고 있었다.

## 결정

값을 SSM Parameter Store Standard 등급의 **SecureString**(KMS `aws/ssm` 관리형 키로 암호화)으로 옮긴다.

- 경로는 `/bali-dev/<이름>`이고, EC2 역할에는 이 경로의 `ssm:GetParameter`만 준다.
- Terraform이 값을 아는 항목은 Terraform으로 만든다. 외부에서 받은 값(Apple 키 등)은 Terraform이 껍데기만
  만들고(`ignore_changes`), 값은 CLI로 넣는다. 상태 파일에 평문이 남지 않게 하려는 기존 방식을 유지했다.
- `fetch-env.sh`는 값을 읽는 함수 하나만 바꿨다. `.env` 형식은 그대로다.

## 검토한 대안

- 시크릿 11개를 JSON 하나로 합치기: 월 약 $4 절감. 하지만 값 하나를 고칠 때 JSON 전체를 다시 써야 하고,
  형식이 한 번 깨지면 모든 값을 읽지 못한다.
- 그대로 유지: 쓰지 않는 자동 교체 기능에 비용을 계속 낸다.

## 결과

- 얻는 것: 시크릿 저장 비용이 0이 된다. 값마다 따로 두는 구조와 IAM 접근 제어, CloudTrail 기록은 그대로다.
- 감수하는 것:
  - 자동 교체가 없다. 교체가 필요해지면 다시 검토한다.
  - 값 크기 제한이 4KB다(현재 가장 긴 값은 약 260바이트).
  - 타입을 `String`으로 만들면 평문으로 저장된다. 새 값은 반드시 `SecureString`으로 만든다.
  - CLI로 값을 옮길 때 `--output text`는 끝에 줄바꿈을 붙인다. 이전 때 실제로 겪었고, JSON으로 옮겨 해결했다.
- 이전 검증: 서버에서 새 방식으로 만든 `.env`가 기존 파일과 sha256까지 같은 것을 확인한 뒤 배포했다.
  Secrets Manager는 관찰 기간 동안 롤백용으로 남겨 두고, 이후 삭제한다.

## 관련 문서

- [ADR-0001](./0001-single-ec2-over-ecs-rds-alb.md)
