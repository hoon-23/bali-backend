# 앱 설정 값 저장소. Secrets Manager(시크릿당 월 $0.40) 대신 무료인 Parameter Store Standard 등급을 쓴다.
# 반드시 SecureString(KMS aws/ssm 키로 암호화)으로 만든다. String 타입은 평문으로 저장되니 쓰지 않는다
locals {
  ssm_prefix = "/${var.project}"

  # Terraform이 값을 아는 항목
  ssm_managed = {
    "jwt-secret"       = random_password.jwt_secret.result
    "google-client-id" = var.google_client_id
    "apple-bundle-id"  = var.apple_bundle_id
    "kakao-client-id"  = var.kakao_client_id
    "app-db-password"  = random_password.app_db.result
    "origin-verify"    = random_password.origin_verify.result
  }

  # 값을 Terraform 상태에 남기지 않고 CLI로 직접 넣는 항목(껍데기만 만든다)
  ssm_manual = ["apple-team-id", "apple-key-id", "apple-private-key"]
}

resource "aws_ssm_parameter" "managed" {
  for_each = local.ssm_managed
  name     = "${local.ssm_prefix}/${each.key}"
  type     = "SecureString"
  value    = each.value
}

# 실제 값은 `aws ssm put-parameter --overwrite --type SecureString`으로 넣는다. 이후 Terraform은 값을 건드리지 않는다
resource "aws_ssm_parameter" "manual" {
  for_each = toset(local.ssm_manual)
  name     = "${local.ssm_prefix}/${each.key}"
  type     = "SecureString"
  value    = "unset"

  lifecycle {
    ignore_changes = [value]
  }
}

# 네이버 코드 로그인용 naver-client-id / naver-client-secret은 값이 정해지면 CLI로 같은 경로에 만든다.
# 없으면 fetch-env.sh가 빈 값으로 두고, 서버는 구버전 access token 방식만 받는다
