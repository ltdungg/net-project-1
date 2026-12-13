variable "aws_region" {
  type    = string
  default = "ap-southeast-1"
}

variable "project_name" {
  type    = string
  default = "net-commerce"

  validation {
    condition     = can(regex("^[a-z][a-z0-9-]{2,31}$", var.project_name))
    error_message = "Use 3-32 lowercase letters, digits or hyphens, starting with a letter."
  }
}

variable "instance_type" {
  description = "Use an x86_64 instance; t3.medium has 4 GiB RAM for the build and stack."
  type        = string
  default     = "t3.medium"

  validation {
    condition     = contains(["t3.medium", "t3.large", "t3.xlarge", "t3a.medium", "t3a.large", "t3a.xlarge"], var.instance_type)
    error_message = "Choose t3/t3a medium, large or xlarge. ARM images are not configured."
  }
}

variable "root_volume_size" {
  type    = number
  default = 40

  validation {
    condition     = var.root_volume_size >= 30 && floor(var.root_volume_size) == var.root_volume_size
    error_message = "The root disk must be an integer of at least 30 GiB."
  }
}

variable "key_pair_name" {
  description = "Existing EC2 key pair in the selected AWS account and region."
  type        = string
  default     = "aws-key-pair"

  validation {
    condition     = length(trimspace(var.key_pair_name)) > 0 && var.key_pair_name == trimspace(var.key_pair_name)
    error_message = "Set the name of an existing EC2 key pair without leading or trailing spaces."
  }
}

variable "enable_cloudfront" {
  description = "Create an AWS CloudFront HTTPS distribution (*.cloudfront.net) when domain_name is empty."
  type        = bool
  default     = true
}

variable "domain_name" {
  description = "Optional custom domain name (e.g. shop.example.com). Leave empty to use the AWS CloudFront domain."
  type        = string
  default     = ""

  validation {
    condition     = var.domain_name == "" || can(regex("^([a-zA-Z0-9]([a-zA-Z0-9-]*[a-zA-Z0-9])?\\.)+[a-zA-Z]{2,}$", var.domain_name))
    error_message = "Set an empty string or a valid domain name without protocol, port, or path."
  }
}

variable "route53_zone_id" {
  description = "Existing Route 53 Hosted Zone ID for domain_name (optional)."
  type        = string
  default     = ""
}

variable "create_route53_zone" {
  description = "Create a Route 53 public hosted zone when domain_name is set and route53_zone_id is empty."
  type        = bool
  default     = false
}

