output "instance_id" {
  value = aws_instance.app.id
}

output "aws_region" {
  value = var.region
}

output "alb_dns_name" {
  description = "Public HTTP URL hostname for the API gateway; null when enable_alb is false."
  value       = var.enable_alb ? aws_lb.app[0].dns_name : null
}

output "ecr_repository_url" {
  value = aws_ecr_repository.app.repository_url
}

output "deployer_user_name" {
  description = "Create an access key for this user in the console, then store it as GitHub secrets."
  value       = aws_iam_user.deployer.name
}

output "github_repo_variables" {
  description = "Create these as GitHub repo VARIABLES (Settings > Secrets and variables > Actions > Variables)."
  value = {
    AWS_REGION     = var.region
    INSTANCE_ID    = aws_instance.app.id
    ECR_REPOSITORY = aws_ecr_repository.app.name
  }
}
