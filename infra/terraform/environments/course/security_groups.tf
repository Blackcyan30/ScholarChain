resource "aws_security_group" "ingress" {
  name        = "${local.name_prefix}-ingress"
  description = "Approved HTTPS ingress for the runtime entry point"
  vpc_id      = aws_vpc.course.id
}

resource "aws_security_group" "runtime" {
  name        = "${local.name_prefix}-runtime"
  description = "Private runtime tasks"
  vpc_id      = aws_vpc.course.id
}

resource "aws_security_group" "worker" {
  name        = "${local.name_prefix}-worker"
  description = "Private ingestion and background workers"
  vpc_id      = aws_vpc.course.id
}

resource "aws_security_group" "neptune_loader" {
  count = local.neptune_loader_configured ? 1 : 0

  name        = local.neptune_loader_name
  description = "Private one-shot loader with scoped data-plane egress"
  vpc_id      = aws_vpc.course.id
}

resource "aws_security_group" "neptune" {
  name        = "${local.name_prefix}-neptune"
  description = "Graph database in private data subnets"
  vpc_id      = aws_vpc.course.id
}

resource "aws_security_group" "emr_primary" {
  name        = "${local.name_prefix}-emr-primary"
  description = "EMR primary instances in private application subnets"
  vpc_id      = aws_vpc.course.id

  tags = { "for-use-with-amazon-emr-managed-policies" = "true" }
}

resource "aws_security_group" "emr_core" {
  name        = "${local.name_prefix}-emr-core"
  description = "EMR core and task instances in private application subnets"
  vpc_id      = aws_vpc.course.id

  tags = { "for-use-with-amazon-emr-managed-policies" = "true" }
}

resource "aws_security_group" "emr_service" {
  name        = "${local.name_prefix}-emr-service"
  description = "EMR service access for private clusters"
  vpc_id      = aws_vpc.course.id

  tags = { "for-use-with-amazon-emr-managed-policies" = "true" }
}

locals {
  graph_client_groups = merge({
    runtime = aws_security_group.runtime.id
    worker  = aws_security_group.worker.id
    }, {
    for group in aws_security_group.neptune_loader : "neptune_loader" => group.id
  })
  emr_instance_groups = {
    primary = aws_security_group.emr_primary.id
    core    = aws_security_group.emr_core.id
  }
  emr_instance_routes = {
    for route in setproduct(keys(local.emr_instance_groups), keys(local.emr_instance_groups), ["tcp", "udp", "icmp"]) :
    join("-", route) => { source = route[0], destination = route[1], protocol = route[2] }
  }
  service_egress_groups = merge(local.graph_client_groups, {
    emr_primary = aws_security_group.emr_primary.id
    emr_core    = aws_security_group.emr_core.id
  })
  gateway_egress_routes = {
    for route in setproduct(keys(local.service_egress_groups), ["s3", "dynamodb"]) :
    join("-", route) => { role = route[0], service = route[1] }
  }
}

resource "aws_vpc_security_group_ingress_rule" "ingress_https" {
  for_each = var.enable_public_ingress ? var.ingress_ipv4_cidrs : toset([])

  security_group_id = aws_security_group.ingress.id
  cidr_ipv4         = each.key
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
}

resource "aws_vpc_security_group_egress_rule" "ingress_runtime" {
  count = var.enable_public_ingress ? 1 : 0

  security_group_id            = aws_security_group.ingress.id
  referenced_security_group_id = aws_security_group.runtime.id
  ip_protocol                  = "tcp"
  from_port                    = var.service_port
  to_port                      = var.service_port
}

resource "aws_vpc_security_group_ingress_rule" "runtime_ingress" {
  count = var.enable_public_ingress ? 1 : 0

  security_group_id            = aws_security_group.runtime.id
  referenced_security_group_id = aws_security_group.ingress.id
  ip_protocol                  = "tcp"
  from_port                    = var.service_port
  to_port                      = var.service_port
}

resource "aws_vpc_security_group_egress_rule" "graph_client" {
  for_each = local.graph_client_groups

  security_group_id            = each.value
  referenced_security_group_id = aws_security_group.neptune.id
  ip_protocol                  = "tcp"
  from_port                    = 8182
  to_port                      = 8182
}

resource "aws_vpc_security_group_ingress_rule" "neptune_client" {
  for_each = local.graph_client_groups

  security_group_id            = aws_security_group.neptune.id
  referenced_security_group_id = each.value
  ip_protocol                  = "tcp"
  from_port                    = 8182
  to_port                      = 8182
}

resource "aws_vpc_security_group_egress_rule" "neptune_s3_loader" {
  security_group_id = aws_security_group.neptune.id
  prefix_list_id    = aws_vpc_endpoint.gateway["s3"].prefix_list_id
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
}

resource "aws_vpc_security_group_egress_rule" "aws_gateway" {
  for_each = local.gateway_egress_routes

  security_group_id = local.service_egress_groups[each.value.role]
  prefix_list_id    = aws_vpc_endpoint.gateway[each.value.service].prefix_list_id
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
}

resource "aws_vpc_security_group_egress_rule" "private_https" {
  for_each = local.private_nat_enabled ? local.service_egress_groups : {}

  security_group_id = each.value
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
}

resource "aws_vpc_security_group_ingress_rule" "emr_instance" {
  for_each = local.emr_instance_routes

  security_group_id            = local.emr_instance_groups[each.value.destination]
  referenced_security_group_id = local.emr_instance_groups[each.value.source]
  ip_protocol                  = each.value.protocol
  from_port                    = each.value.protocol == "icmp" ? -1 : 0
  to_port                      = each.value.protocol == "icmp" ? -1 : 65535
}

resource "aws_vpc_security_group_egress_rule" "emr_instance" {
  for_each = local.emr_instance_routes

  security_group_id            = local.emr_instance_groups[each.value.source]
  referenced_security_group_id = local.emr_instance_groups[each.value.destination]
  ip_protocol                  = each.value.protocol
  from_port                    = each.value.protocol == "icmp" ? -1 : 0
  to_port                      = each.value.protocol == "icmp" ? -1 : 65535
}

# EMR 7.x and earlier initiate connections in both directions on private ENIs.
resource "aws_vpc_security_group_ingress_rule" "emr_service_to_instance" {
  for_each = local.emr_instance_groups

  security_group_id            = each.value
  referenced_security_group_id = aws_security_group.emr_service.id
  ip_protocol                  = "tcp"
  from_port                    = 8443
  to_port                      = 8443
}

resource "aws_vpc_security_group_egress_rule" "emr_service_to_instance" {
  for_each = local.emr_instance_groups

  security_group_id            = aws_security_group.emr_service.id
  referenced_security_group_id = each.value
  ip_protocol                  = "tcp"
  from_port                    = 8443
  to_port                      = 8443
}

resource "aws_vpc_security_group_ingress_rule" "emr_primary_to_service" {
  security_group_id            = aws_security_group.emr_service.id
  referenced_security_group_id = aws_security_group.emr_primary.id
  ip_protocol                  = "tcp"
  from_port                    = 9443
  to_port                      = 9443
}

resource "aws_vpc_security_group_egress_rule" "emr_primary_to_service" {
  security_group_id            = aws_security_group.emr_primary.id
  referenced_security_group_id = aws_security_group.emr_service.id
  ip_protocol                  = "tcp"
  from_port                    = 9443
  to_port                      = 9443
}

# HTTPS is used by the EMR 8.x service endpoint and private service integrations.
resource "aws_vpc_security_group_ingress_rule" "emr_service_https" {
  for_each = local.emr_instance_groups

  security_group_id            = aws_security_group.emr_service.id
  referenced_security_group_id = each.value
  ip_protocol                  = "tcp"
  from_port                    = 443
  to_port                      = 443
}

resource "aws_vpc_security_group_egress_rule" "emr_service_https" {
  for_each = local.emr_instance_groups

  security_group_id            = each.value
  referenced_security_group_id = aws_security_group.emr_service.id
  ip_protocol                  = "tcp"
  from_port                    = 443
  to_port                      = 443
}
