resource "aws_vpc_security_group_ingress_rule" "runtime_discovery" {
  count = length(local.runtime_http_roles) > 0 ? 1 : 0

  security_group_id            = aws_security_group.runtime.id
  referenced_security_group_id = aws_security_group.runtime.id
  ip_protocol                  = "tcp"
  from_port                    = var.service_port
  to_port                      = var.service_port
  description                  = "Private runtime peers use the declared HTTP port"
}

resource "aws_vpc_security_group_egress_rule" "runtime_discovery" {
  count = length(local.runtime_http_roles) > 0 ? 1 : 0

  security_group_id            = aws_security_group.runtime.id
  referenced_security_group_id = aws_security_group.runtime.id
  ip_protocol                  = "tcp"
  from_port                    = var.service_port
  to_port                      = var.service_port
  description                  = "Private runtime peers use the declared HTTP port"
}

resource "aws_lb" "runtime" {
  count = local.runtime_public ? 1 : 0

  name                       = local.runtime_name
  load_balancer_type         = "application"
  internal                   = false
  security_groups            = [aws_security_group.ingress.id]
  subnets                    = local.public_subnet_ids
  drop_invalid_header_fields = true
  enable_deletion_protection = !var.ephemeral
}

resource "aws_lb_target_group" "runtime" {
  for_each = local.runtime_public ? local.runtime_http_roles : toset([])

  name                 = "${substr(local.name_prefix, 0, 18)}-${each.value}"
  vpc_id               = aws_vpc.course.id
  protocol             = "HTTP"
  port                 = var.service_port
  target_type          = "ip"
  deregistration_delay = 15

  health_check {
    path                = "/readyz"
    matcher             = "200"
    interval            = 15
    timeout             = 5
    healthy_threshold   = 2
    unhealthy_threshold = 3
  }
}

resource "aws_lb_listener" "https" {
  count = local.runtime_public ? 1 : 0

  load_balancer_arn = aws_lb.runtime[0].arn
  port              = 443
  protocol          = "HTTPS"
  certificate_arn   = var.runtime_ingress_certificate_arn
  ssl_policy        = "ELBSecurityPolicy-TLS13-1-2-2021-06"

  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.runtime["query"].arn
  }
}

locals {
  runtime_http_paths = {
    graph    = ["/v1/graph/*"]
    evidence = ["/v1/evidence/*", "/v1/queries/*/evidence", "/v1/explain/*"]
  }
}

resource "aws_lb_listener_rule" "runtime" {
  for_each = local.runtime_public ? {
    for component, paths in local.runtime_http_paths : component => paths
    if contains(local.runtime_http_roles, component)
  } : {}

  listener_arn = aws_lb_listener.https[0].arn
  priority     = each.key == "evidence" ? 100 : 110

  action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.runtime[each.key].arn
  }

  condition {
    path_pattern {
      values = each.value
    }
  }
}

output "runtime_ingress_dns_name" {
  value = one(aws_lb.runtime[*].dns_name)
}
