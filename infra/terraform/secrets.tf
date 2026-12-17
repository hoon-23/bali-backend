resource "random_password" "jwt_secret" {
  length  = 48
  special = false
}
