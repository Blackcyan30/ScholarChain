locals {
  availability_zone_index = {
    for index, zone in sort(tolist(var.availability_zones)) : zone => index
  }
  # Keep the free public wiring when removing only NAT from a retained Hadoop setup.
  public_network_enabled = var.enable_private_egress || var.enable_public_ingress || local.pipeline_four_stage
  private_nat_enabled    = var.enable_private_egress && !var.course_retire_nat
  first_zone             = sort(tolist(var.availability_zones))[0]
  vpc_cidr               = "10.72.0.0/16"

  app_subnet_ids    = [for subnet in aws_subnet.app : subnet.id]
  data_subnet_ids   = [for subnet in aws_subnet.data : subnet.id]
  public_subnet_ids = [for subnet in aws_subnet.public : subnet.id]
}

resource "aws_vpc" "course" {
  cidr_block           = local.vpc_cidr
  enable_dns_support   = true
  enable_dns_hostnames = true

  tags = {
    Name = local.name_prefix
    # EMR's managed service role needs this tag on resources it may use.
    "for-use-with-amazon-emr-managed-policies" = "true"
  }
}

resource "aws_subnet" "app" {
  for_each = local.availability_zone_index

  vpc_id                  = aws_vpc.course.id
  availability_zone       = each.key
  cidr_block              = cidrsubnet(local.vpc_cidr, 4, each.value)
  map_public_ip_on_launch = false

  tags = {
    Name                                       = "${local.name_prefix}-app-${each.key}"
    "for-use-with-amazon-emr-managed-policies" = "true"
  }
}

resource "aws_subnet" "data" {
  for_each = local.availability_zone_index

  vpc_id                  = aws_vpc.course.id
  availability_zone       = each.key
  cidr_block              = cidrsubnet(local.vpc_cidr, 4, each.value + 4)
  map_public_ip_on_launch = false

  tags = { Name = "${local.name_prefix}-data-${each.key}" }
}

resource "aws_subnet" "public" {
  for_each = local.public_network_enabled ? local.availability_zone_index : {}

  vpc_id                  = aws_vpc.course.id
  availability_zone       = each.key
  cidr_block              = cidrsubnet(local.vpc_cidr, 4, each.value + 8)
  map_public_ip_on_launch = false

  tags = { Name = "${local.name_prefix}-public-${each.key}" }
}

resource "aws_internet_gateway" "public" {
  count = local.public_network_enabled ? 1 : 0

  vpc_id = aws_vpc.course.id
  tags   = { Name = "${local.name_prefix}-public" }
}

resource "aws_route_table" "public" {
  count = local.public_network_enabled ? 1 : 0

  vpc_id = aws_vpc.course.id
  tags   = { Name = "${local.name_prefix}-public" }
}

resource "aws_route" "public_ipv4" {
  count = local.public_network_enabled ? 1 : 0

  route_table_id         = aws_route_table.public[0].id
  destination_cidr_block = "0.0.0.0/0"
  gateway_id             = aws_internet_gateway.public[0].id
}

resource "aws_route_table_association" "public" {
  for_each = aws_subnet.public

  subnet_id      = each.value.id
  route_table_id = aws_route_table.public[0].id
}

resource "aws_eip" "nat" {
  count = local.private_nat_enabled ? 1 : 0

  domain = "vpc"
  tags   = { Name = "${local.name_prefix}-nat" }
}

resource "aws_nat_gateway" "private_egress" {
  count = local.private_nat_enabled ? 1 : 0

  allocation_id = aws_eip.nat[0].id
  subnet_id     = aws_subnet.public[local.first_zone].id
  tags          = { Name = "${local.name_prefix}-nat" }

  depends_on = [aws_route.public_ipv4, aws_route_table_association.public]
}

resource "aws_route_table" "app" {
  for_each = local.availability_zone_index

  vpc_id = aws_vpc.course.id
  tags   = { Name = "${local.name_prefix}-app-${each.key}" }
}

resource "aws_route" "app_egress" {
  for_each = local.private_nat_enabled ? local.availability_zone_index : {}

  route_table_id         = aws_route_table.app[each.key].id
  destination_cidr_block = "0.0.0.0/0"
  nat_gateway_id         = aws_nat_gateway.private_egress[0].id
}

resource "aws_route_table_association" "app" {
  for_each = aws_subnet.app

  subnet_id      = each.value.id
  route_table_id = aws_route_table.app[each.key].id
}

resource "aws_route_table" "data" {
  for_each = local.availability_zone_index

  vpc_id = aws_vpc.course.id
  tags   = { Name = "${local.name_prefix}-data-${each.key}" }
}

resource "aws_route_table_association" "data" {
  for_each = aws_subnet.data

  subnet_id      = each.value.id
  route_table_id = aws_route_table.data[each.key].id
}

resource "aws_vpc_endpoint" "gateway" {
  for_each = toset(["s3", "dynamodb"])

  vpc_id            = aws_vpc.course.id
  service_name      = "com.amazonaws.${var.region}.${each.key}"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = concat(values(aws_route_table.app)[*].id, values(aws_route_table.data)[*].id)

  tags = { Name = "${local.name_prefix}-${each.key}" }
}
