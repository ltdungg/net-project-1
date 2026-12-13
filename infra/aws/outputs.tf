output "public_ip" {
  description = "Stable public IPv4; point your optional domain A record here."
  value       = aws_eip.app.public_ip
}

output "instance_id" {
  value = aws_instance.app.id
}

output "cloudfront_domain" {
  description = "AWS-managed CloudFront HTTPS domain when enabled and DOMAIN is empty."
  value       = try(aws_cloudfront_distribution.app[0].domain_name, "")
}

output "site_url" {
  description = "Primary site URL (custom domain, CloudFront HTTPS domain, or EC2 IP)."
  value = (
    var.domain_name != ""
    ? "https://${var.domain_name}"
    : (local.use_cloudfront ? "https://${aws_cloudfront_distribution.app[0].domain_name}" : "http://${aws_eip.app.public_ip}")
  )
}

output "route53_zone_id" {
  description = "Route 53 Hosted Zone ID if created or supplied."
  value       = local.create_route53_zone ? aws_route53_zone.app[0].zone_id : var.route53_zone_id
}

output "route53_name_servers" {
  description = "Name servers to set at your domain registrar if Terraform created the Route 53 zone."
  value       = try(aws_route53_zone.app[0].name_servers, [])
}

output "demo_url" {
  description = "Direct HTTP EC2 URL."
  value       = "http://${aws_eip.app.public_ip}"
}
