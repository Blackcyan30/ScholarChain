locals {
  name_prefix = "scholarchain-${var.environment}"
  tags = {
    Course      = "CS441"
    Project     = "ScholarChain"
    Environment = var.environment
    Owner       = var.owner
    Expiration  = var.expiration_date
  }
}

resource "aws_budgets_budget" "course" {
  count = var.budget_notification_email == null ? 0 : 1

  name              = "${local.name_prefix}-course-cap"
  account_id        = var.aws_account_id
  budget_type       = "COST"
  limit_amount      = "25"
  limit_unit        = "USD"
  time_unit         = "ANNUALLY"
  time_period_start = "${substr(var.expiration_date, 0, 4)}-01-01_00:00"
  time_period_end   = "${var.expiration_date}_23:59"

  dynamic "notification" {
    for_each = toset(["50", "80", "100"])

    content {
      comparison_operator        = "GREATER_THAN"
      threshold                  = tonumber(notification.value)
      threshold_type             = "PERCENTAGE"
      notification_type          = "ACTUAL"
      subscriber_email_addresses = [var.budget_notification_email]
    }
  }
}

output "region" {
  description = "Deployment region for the course environment."
  value       = var.region
}

output "environment" {
  description = "Environment name used in resource naming and tagging."
  value       = var.environment
}
